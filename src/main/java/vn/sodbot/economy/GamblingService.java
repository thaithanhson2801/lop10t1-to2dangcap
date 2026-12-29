package vn.sodbot.economy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ConcurrentHashMap;

public final class GamblingService {
    public static final long DAILY_REWARD = 50_000L;
    public static final long MINIMUM_BET = 10_000L;
    public static final long MAX_AMOUNT = 1_000_000_000_000L;
    public static final long ROUND_DURATION_MILLIS = 15_000L;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<String> BAU_CUA_ANIMALS =
            List.of("bau", "cua", "tom", "ca", "ga", "nai");
    private static final Map<String, String> BAU_CUA_LABELS = Map.of(
            "bau", "🥒 Bầu",
            "cua", "🦀 Cua",
            "tom", "🦐 Tôm",
            "ca", "🐟 Cá",
            "ga", "🐓 Gà",
            "nai", "🦌 Nai");

    private final Path file;
    private Data data;
    private final Map<String, Long> resultCooldownUntil = new ConcurrentHashMap<>();
    private final Set<String> guildsUnderMaintenance = new HashSet<>();

    public GamblingService(Path file) throws IOException {
        this.file = file;
        this.data = load();
    }

    public synchronized long balance(String userId) {
        Account account = data.accounts.get(userId);
        return account == null ? 0L : account.balance;
    }

    public synchronized DailyResult claimDaily(String userId) throws IOException {
        LocalDate today = LocalDate.now(VIETNAM_ZONE);
        Account existing = data.accounts.get(userId);
        if (existing != null && existing.lastDailyDate != null) {
            LocalDate lastClaim = LocalDate.parse(existing.lastDailyDate);
            if (!lastClaim.isBefore(today)) {
                return new DailyResult(false, 0L, existing.balance, lastClaim.plusDays(1));
            }
        }

        Data next = data.copy();
        Account account = next.accounts.computeIfAbsent(userId, ignored -> new Account());
        account.balance = Math.addExact(account.balance, DAILY_REWARD);
        account.lastDailyDate = today.toString();
        save(next);
        data = next;
        return new DailyResult(true, DAILY_REWARD, account.balance, today.plusDays(1));
    }

    public synchronized boolean transfer(String senderId, String recipientId, long amount) throws IOException {
        requirePositiveAmount(amount);
        if (senderId.equals(recipientId)) {
            throw new IllegalArgumentException("Bạn không thể chuyển tiền cho chính mình.");
        }
        Account sender = data.accounts.get(senderId);
        if (sender == null || sender.balance < amount) {
            return false;
        }

        Data next = data.copy();
        Account nextSender = next.accounts.get(senderId);
        Account nextRecipient = next.accounts.computeIfAbsent(recipientId, ignored -> new Account());
        nextSender.balance -= amount;
        nextRecipient.balance = Math.addExact(nextRecipient.balance, amount);
        save(next);
        data = next;
        return true;
    }

    public synchronized void addMoney(String userId, long amount) throws IOException {
        requirePositiveAmount(amount);
        Data next = data.copy();
        Account account = next.accounts.computeIfAbsent(userId, ignored -> new Account());
        account.balance = Math.addExact(account.balance, amount);
        save(next);
        data = next;
    }

    public synchronized boolean removeMoney(String userId, long amount) throws IOException {
        requirePositiveAmount(amount);
        Account existing = data.accounts.get(userId);
        if (existing == null || existing.balance < amount) {
            return false;
        }
        Data next = data.copy();
        next.accounts.get(userId).balance -= amount;
        save(next);
        data = next;
        return true;
    }

    public synchronized int resetAllBalances() throws IOException {
        Data next = data.copy();
        int affected = 0;
        for (Account account : next.accounts.values()) {
            if (account.balance > 0) {
                account.balance = 0L;
                affected++;
            }
        }
        next.rounds.clear();
        resultCooldownUntil.clear();
        save(next);
        data = next;
        return affected;
    }

    public synchronized List<BalanceEntry> topBalances(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 25));
        return data.accounts.entrySet().stream()
                .filter(entry -> entry.getValue() != null && entry.getValue().balance > 0)
                .sorted((left, right) -> Long.compare(right.getValue().balance, left.getValue().balance))
                .limit(safeLimit)
                .map(entry -> new BalanceEntry(entry.getKey(), entry.getValue().balance))
                .toList();
    }

    public synchronized BetPlacement placeBet(
            String game,
            String panelMessageId,
            String guildId,
            String channelId,
            String userId,
            long amount,
            String choice) throws IOException {
        if (guildsUnderMaintenance.contains(guildId)) {
            return BetPlacement.rejected("Server đang được dựng lại; hiện không thể đặt cược.", null);
        }
        String normalizedGame = normalize(game);
        String normalizedChoice = normalize(choice);
        if (!normalizedGame.equals("taixiu") && !normalizedGame.equals("baucua")) {
            throw new IllegalArgumentException("Trò chơi không hợp lệ.");
        }
        validateBet(amount);
        validateChoice(normalizedGame, normalizedChoice);

        String key = roundKey(normalizedGame, panelMessageId);
        Long cooldownUntil = resultCooldownUntil.get(key);
        if (cooldownUntil != null) {
            if (System.currentTimeMillis() < cooldownUntil) {
                long seconds = (cooldownUntil - System.currentTimeMillis() + 999L) / 1000L;
                throw new IllegalArgumentException("Vòng vừa kết thúc; hãy chờ **" + seconds
                        + "** giây để bắt đầu vòng tiếp theo.");
            }
            resultCooldownUntil.remove(key);
        }
        RoundState currentRound = data.rounds.get(key);
        if (currentRound != null) {
            if (!currentRound.guildId.equals(guildId) || !currentRound.channelId.equals(channelId)) {
                throw new IllegalArgumentException("Panel cược không hợp lệ.");
            }
            if (System.currentTimeMillis() >= currentRound.closesAtEpochMillis) {
                return BetPlacement.rejected(
                        "Vòng cược đã hết 15 giây; hãy chờ kết quả rồi vào vòng tiếp theo.",
                        toOpenRound(key, currentRound));
            }
            if (currentRound.bets.containsKey(userId)) {
                return BetPlacement.rejected("Bạn đã cược vòng này rồi; mỗi người chỉ được cược một lần.", null);
            }
        }

        Account existingAccount = data.accounts.get(userId);
        if (existingAccount == null || existingAccount.balance < amount) {
            throw new IllegalArgumentException("Số dư không đủ. Hãy dùng `/daily` để nhận 50.000 mỗi ngày.");
        }

        Data next = data.copy();
        Account account = next.accounts.get(userId);
        account.balance -= amount;
        RoundState round = next.rounds.get(key);
        boolean started = round == null;
        if (started) {
            round = new RoundState();
            round.roundId = UUID.randomUUID().toString();
            round.guildId = guildId;
            round.channelId = channelId;
            round.panelMessageId = panelMessageId;
            round.game = normalizedGame;
            round.closesAtEpochMillis = System.currentTimeMillis() + ROUND_DURATION_MILLIS;
            next.rounds.put(key, round);
        }
        round.bets.put(userId, new StoredBet(normalizedChoice, amount));
        save(next);
        data = next;
        return BetPlacement.accepted(
                started, toOpenRound(key, round), round.bets.size(), amount, account.balance);
    }

    public synchronized List<OpenRound> openRounds() {
        return data.rounds.entrySet().stream()
                .map(entry -> toOpenRound(entry.getKey(), entry.getValue()))
                .toList();
    }

    public synchronized boolean beginGuildMaintenance(String guildId) {
        if (guildsUnderMaintenance.contains(guildId)
                || data.rounds.values().stream().anyMatch(round -> guildId.equals(round.guildId))) {
            return false;
        }
        guildsUnderMaintenance.add(guildId);
        return true;
    }

    public synchronized void endGuildMaintenance(String guildId) {
        guildsUnderMaintenance.remove(guildId);
    }

    public synchronized Optional<RoundResult> settleRound(String key, String roundId) throws IOException {
        RoundState currentRound = data.rounds.get(key);
        if (currentRound == null || !currentRound.roundId.equals(roundId)
                || System.currentTimeMillis() < currentRound.closesAtEpochMillis) {
            return Optional.empty();
        }

        Data next = data.copy();
        RoundState round = next.rounds.get(key);
        List<String> dice = new ArrayList<>(3);
        int total = 0;
        boolean triple = false;
        String outcome = "";
        if (round.game.equals("taixiu")) {
            int first = ThreadLocalRandom.current().nextInt(1, 7);
            int second = ThreadLocalRandom.current().nextInt(1, 7);
            int third = ThreadLocalRandom.current().nextInt(1, 7);
            dice.add(Integer.toString(first));
            dice.add(Integer.toString(second));
            dice.add(Integer.toString(third));
            total = first + second + third;
            triple = first == second && second == third;
            outcome = total >= 11 ? "tai" : "xiu";
        } else {
            for (int index = 0; index < 3; index++) {
                dice.add(BAU_CUA_ANIMALS.get(ThreadLocalRandom.current().nextInt(BAU_CUA_ANIMALS.size())));
            }
        }

        List<BetOutcome> betOutcomes = new ArrayList<>();
        for (Map.Entry<String, StoredBet> entry : round.bets.entrySet()) {
            String userId = entry.getKey();
            StoredBet bet = entry.getValue();
            int matches = 0;
            boolean won;
            long profit;
            if (round.game.equals("taixiu")) {
                won = !triple && outcome.equals(bet.choice);
                profit = won ? bet.amount : 0L;
            } else {
                matches = (int) dice.stream().filter(face -> face.equals(bet.choice)).count();
                won = matches > 0;
                profit = Math.multiplyExact(bet.amount, matches);
            }
            Account account = next.accounts.computeIfAbsent(userId, ignored -> new Account());
            account.balance = Math.addExact(account.balance, profit);
            betOutcomes.add(new BetOutcome(userId, bet.choice, bet.amount, matches, won, profit, account.balance));
        }

        next.rounds.remove(key);
        resultCooldownUntil.put(key, System.currentTimeMillis() + 5_000L);
        save(next);
        data = next;
        return Optional.of(new RoundResult(
                key, round.roundId, round.guildId, round.channelId, round.panelMessageId, round.game,
                List.copyOf(dice), total, outcome, triple, List.copyOf(betOutcomes)));
    }

    private static void validateChoice(String game, String choice) {
        if (game.equals("taixiu") && !choice.equals("tai") && !choice.equals("xiu")) {
            throw new IllegalArgumentException("Hãy chọn **Tài** hoặc **Xỉu**.");
        }
        if (game.equals("baucua") && !BAU_CUA_ANIMALS.contains(choice)) {
            throw new IllegalArgumentException("Hãy chọn một trong sáu mặt Bầu Cua.");
        }
    }

    private static String roundKey(String game, String panelMessageId) {
        if (panelMessageId == null || panelMessageId.isBlank()) {
            throw new IllegalArgumentException("Không xác định được panel trò chơi.");
        }
        return game + ":" + panelMessageId;
    }

    private static OpenRound toOpenRound(String key, RoundState round) {
        return new OpenRound(key, round.roundId, round.guildId, round.channelId, round.game,
                round.panelMessageId, round.closesAtEpochMillis, round.bets.size());
    }

    public record BetPlacement(
            boolean accepted,
            boolean roundStarted,
            String error,
            OpenRound round,
            int playerCount,
            long amount,
            long balance) {
        private static BetPlacement accepted(
                boolean started, OpenRound round, int playerCount, long amount, long balance) {
            return new BetPlacement(true, started, "", round, playerCount, amount, balance);
        }

        private static BetPlacement rejected(String error, OpenRound round) {
            return new BetPlacement(false, false, error, round, 0, 0L, 0L);
        }
    }

    public record OpenRound(
            String key,
            String roundId,
            String guildId,
            String channelId,
            String game,
            String panelMessageId,
            long closesAtEpochMillis,
            int playerCount) {
    }

    public record BetOutcome(
            String userId,
            String choice,
            long amount,
            int matches,
            boolean won,
            long profit,
            long balance) {
    }

    public record BalanceEntry(String userId, long balance) {
    }

    public record RoundResult(
            String key,
            String roundId,
            String guildId,
            String channelId,
            String panelMessageId,
            String game,
            List<String> dice,
            int total,
            String outcome,
            boolean triple,
            List<BetOutcome> bets) {
    }

    public synchronized Code createCode(String requestedCode, long amount, int maxUses, String creatorId)
            throws IOException {
        requirePositiveAmount(amount);
        if (maxUses < 1 || maxUses > 1_000_000) {
            throw new IllegalArgumentException("Số lượt dùng mã phải từ 1 đến 1.000.000.");
        }
        String codeText = requestedCode == null ? "" : requestedCode.trim().toUpperCase(Locale.ROOT);
        if (codeText.isBlank()) {
            codeText = generateCode(data.codes);
        } else if (!codeText.matches("[A-Z0-9_-]{3,32}")) {
            throw new IllegalArgumentException("Mã chỉ được có 3–32 ký tự: chữ cái, số, gạch ngang hoặc gạch dưới.");
        }
        if (data.codes.containsKey(codeText)) {
            throw new IllegalArgumentException("Mã này đã tồn tại.");
        }

        Data next = data.copy();
        StoredCode code = new StoredCode();
        code.code = codeText;
        code.amount = amount;
        code.maxUses = maxUses;
        code.creatorId = creatorId;
        next.codes.put(codeText, code);
        save(next);
        data = next;
        return new Code(code.code, code.amount, code.maxUses, code.redeemedUsers.size(), code.creatorId);
    }

    public synchronized Redemption redeemCode(String requestedCode, String userId) throws IOException {
        String codeText = requestedCode == null ? "" : requestedCode.trim().toUpperCase(Locale.ROOT);
        StoredCode existing = data.codes.get(codeText);
        if (existing == null) {
            return Redemption.failure("Mã không tồn tại.");
        }
        if (existing.redeemedUsers.contains(userId)) {
            return Redemption.failure("Bạn đã sử dụng mã này rồi.");
        }
        if (existing.redeemedUsers.size() >= existing.maxUses) {
            return Redemption.failure("Mã đã hết lượt sử dụng.");
        }

        Data next = data.copy();
        StoredCode code = next.codes.get(codeText);
        code.redeemedUsers.add(userId);
        Account account = next.accounts.computeIfAbsent(userId, ignored -> new Account());
        account.balance = Math.addExact(account.balance, code.amount);
        save(next);
        data = next;
        return Redemption.success(code.code, code.amount, code.redeemedUsers.size(), code.maxUses, account.balance);
    }

    public static String animalLabel(String animal) {
        return BAU_CUA_LABELS.getOrDefault(normalize(animal), animal);
    }

    private static void validateBet(long bet) {
        if (bet < MINIMUM_BET) {
            throw new IllegalArgumentException("Mức cược tối thiểu là **10.000**.");
        }
        if (bet > MAX_AMOUNT) {
            throw new IllegalArgumentException("Số tiền tối đa mỗi lần là **1.000.000.000.000**.");
        }
    }

    private static void requirePositiveAmount(long amount) {
        if (amount <= 0 || amount > MAX_AMOUNT) {
            throw new IllegalArgumentException("Số tiền phải từ 1 đến 1.000.000.000.000.");
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String generateCode(Map<String, StoredCode> codes) {
        String code;
        do {
            code = "SOD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        } while (codes.containsKey(code));
        return code;
    }

    private Data load() throws IOException {
        if (Files.notExists(file)) {
            Data empty = new Data();
            save(empty);
            return empty;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Data loaded = GSON.fromJson(reader, Data.class);
            if (loaded == null) {
                throw new IOException("File " + file + " không chứa dữ liệu ví hợp lệ.");
            }
            loaded.normalize();
            return loaded;
        } catch (JsonParseException exception) {
            throw new IOException("Không đọc được dữ liệu ví trong " + file + ".", exception);
        }
    }

    private void save(Data value) throws IOException {
        Path absoluteFile = file.toAbsolutePath();
        Files.createDirectories(absoluteFile.getParent());
        Path temporary = absoluteFile.resolveSibling(absoluteFile.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            GSON.toJson(value, writer);
        }
        try {
            Files.move(temporary, absoluteFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, absoluteFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public record DailyResult(boolean claimed, long amount, long balance, LocalDate nextClaimDate) {
    }

    public record Code(String code, long amount, int maxUses, int used, String creatorId) {
    }

    public record Redemption(boolean accepted, String code, long amount, int used, int maxUses, long balance,
                             String error) {
        private static Redemption success(String code, long amount, int used, int maxUses, long balance) {
            return new Redemption(true, code, amount, used, maxUses, balance, "");
        }

        private static Redemption failure(String error) {
            return new Redemption(false, "", 0L, 0, 0, 0L, error);
        }
    }

    private static final class Data {
        private Map<String, Account> accounts = new LinkedHashMap<>();
        private Map<String, StoredCode> codes = new LinkedHashMap<>();
        private Map<String, RoundState> rounds = new LinkedHashMap<>();

        private Data copy() {
            Data copy = new Data();
            accounts.forEach((userId, account) -> copy.accounts.put(userId, account.copy()));
            codes.forEach((codeText, code) -> copy.codes.put(codeText, code.copy()));
            rounds.forEach((key, round) -> copy.rounds.put(key, round.copy()));
            return copy;
        }

        private void normalize() throws IOException {
            if (accounts == null) {
                accounts = new LinkedHashMap<>();
            }
            if (codes == null) {
                codes = new LinkedHashMap<>();
            }
            if (rounds == null) {
                rounds = new LinkedHashMap<>();
            }
            for (Map.Entry<String, Account> entry : accounts.entrySet()) {
                Account account = entry.getValue();
                if (account == null || account.balance < 0L) {
                    throw new IOException("Dữ liệu số dư không hợp lệ trong " + fileDescription());
                }
                if (account.lastDailyDate != null) {
                    try {
                        LocalDate.parse(account.lastDailyDate);
                    } catch (RuntimeException exception) {
                        throw new IOException("Dữ liệu nhận tiền ngày không hợp lệ trong " + fileDescription(),
                                exception);
                    }
                }
            }
            for (Map.Entry<String, StoredCode> entry : codes.entrySet()) {
                StoredCode code = entry.getValue();
                if (code == null || code.code == null || code.amount <= 0L || code.maxUses < 1
                        || code.redeemedUsers == null || code.redeemedUsers.size() > code.maxUses) {
                    throw new IOException("Dữ liệu mã nhận tiền không hợp lệ.");
                }
            }
            for (Map.Entry<String, RoundState> entry : rounds.entrySet()) {
                RoundState round = entry.getValue();
                if (round == null || round.roundId == null || round.guildId == null || round.game == null
                        || round.channelId == null || round.panelMessageId == null
                        || round.closesAtEpochMillis <= 0L || round.bets == null || round.bets.isEmpty()
                        || (!round.game.equals("taixiu") && !round.game.equals("baucua"))
                        || !entry.getKey().equals(roundKey(round.game, round.panelMessageId))) {
                    throw new IOException("Dữ liệu vòng cược đang mở không hợp lệ.");
                }
                for (StoredBet bet : round.bets.values()) {
                    if (bet == null || bet.amount < MINIMUM_BET || bet.amount > MAX_AMOUNT) {
                        throw new IOException("Dữ liệu cược trong vòng đang mở không hợp lệ.");
                    }
                    try {
                        validateChoice(round.game, bet.choice);
                    } catch (IllegalArgumentException exception) {
                        throw new IOException("Lựa chọn cược trong vòng đang mở không hợp lệ.", exception);
                    }
                }
            }
        }

        private String fileDescription() {
            return "data/gambling-state.json";
        }
    }

    private static final class Account {
        private long balance;
        private String lastDailyDate;

        private Account copy() {
            Account copy = new Account();
            copy.balance = balance;
            copy.lastDailyDate = lastDailyDate;
            return copy;
        }
    }

    private static final class StoredCode {
        private String code;
        private long amount;
        private int maxUses;
        private String creatorId;
        private Set<String> redeemedUsers = new HashSet<>();

        private StoredCode copy() {
            StoredCode copy = new StoredCode();
            copy.code = code;
            copy.amount = amount;
            copy.maxUses = maxUses;
            copy.creatorId = creatorId;
            copy.redeemedUsers = new HashSet<>(redeemedUsers);
            return copy;
        }
    }

    private static final class RoundState {
        private String roundId;
        private String guildId;
        private String channelId;
        private String panelMessageId;
        private String game;
        private long closesAtEpochMillis;
        private Map<String, StoredBet> bets = new LinkedHashMap<>();

        private RoundState copy() {
            RoundState copy = new RoundState();
            copy.roundId = roundId;
            copy.guildId = guildId;
            copy.channelId = channelId;
            copy.panelMessageId = panelMessageId;
            copy.game = game;
            copy.closesAtEpochMillis = closesAtEpochMillis;
            bets.forEach((userId, bet) -> copy.bets.put(userId, bet.copy()));
            return copy;
        }
    }

    private static final class StoredBet {
        private String choice;
        private long amount;

        private StoredBet(String choice, long amount) {
            this.choice = choice;
            this.amount = amount;
        }

        private StoredBet copy() {
            return new StoredBet(choice, amount);
        }
    }
}
