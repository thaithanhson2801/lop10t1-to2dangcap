package vn.sodbot.game;

import vn.sodbot.storage.GameStore;
import vn.sodbot.storage.GameStore.Data;
import vn.sodbot.storage.GameStore.GameState;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class WordChainGameService {
    private final GameStore store;
    private final WordDictionary dictionary;
    private final boolean resetOnFail;
    private Data data;

    public WordChainGameService(GameStore store, WordDictionary dictionary, boolean resetOnFail) throws IOException {
        this.store = store;
        this.dictionary = dictionary;
        this.resetOnFail = resetOnFail;
        this.data = store.load();
    }

    public synchronized void configureChannel(String guildId, String channelId) throws IOException {
        Data next = data.copy();
        next.channels.put(guildId, channelId);
        next.games.put(guildId, newGame());
        store.save(next);
        data = next;
    }

    public synchronized Optional<String> configuredChannel(String guildId) {
        return Optional.ofNullable(data.channels.get(guildId));
    }

    public synchronized boolean reset(String guildId) throws IOException {
        if (!data.channels.containsKey(guildId)) {
            return false;
        }
        Data next = data.copy();
        next.games.put(guildId, newGame());
        store.save(next);
        data = next;
        return true;
    }

    public synchronized Optional<String> currentWord(String guildId) {
        GameState state = data.games.get(guildId);
        return state == null ? Optional.empty() : Optional.of(state.currentWord);
    }

    public synchronized Optional<Result> submit(
            String guildId, String channelId, String userId, String rawMessage) throws IOException {
        if (!channelId.equals(data.channels.get(guildId))) {
            return Optional.empty();
        }

        GameState current = data.games.get(guildId);
        if (current == null) {
            return Optional.of(new Result(ResultType.NOT_STARTED, "Ván chưa bắt đầu. Admin hãy dùng /noitu-reset."));
        }
        if (current.finished) {
            return Optional.of(new Result(
                    ResultType.FINISHED,
                    "Ván này đã kết thúc. Admin có thể dùng /noitu-reset để mở ván mới."));
        }

        String word = WordDictionary.normalize(rawMessage);
        String error = validate(current, word, userId);
        if (error != null) {
            if (resetOnFail) {
                Data next = data.copy();
                GameState newGame = newGame();
                next.games.put(guildId, newGame);
                store.save(next);
                data = next;
                error += " Ván mới bắt đầu với từ: **" + newGame.currentWord + "**.";
            }
            return Optional.of(new Result(ResultType.INVALID, error));
        }

        Data next = data.copy();
        GameState updated = next.games.get(guildId);
        updated.currentWord = word;
        updated.lastUserId = userId;
        updated.streak++;
        updated.usedWords.add(word);
        next.scores.computeIfAbsent(guildId, ignored -> new java.util.HashMap<>())
                .merge(userId, 1, Integer::sum);
        int points = next.scores.get(guildId).get(userId);
        String feedback;
        if (dictionary.hasUnusedSuccessor(word, updated.usedWords)) {
            feedback = "✅ Nối đúng! Tiếp theo bắt đầu bằng **" + lastSyllable(word)
                    + "** · Bạn có **" + points + "** điểm.";
        } else {
            GameState newGame = newGame();
            next.games.put(guildId, newGame);
            feedback = "🎉 Không còn từ chưa dùng bắt đầu bằng **" + lastSyllable(word)
                    + "**. **Bạn thắng ván này!** Ván mới bắt đầu với **" + newGame.currentWord
                    + "** · Bạn có **" + points + "** điểm.";
        }
        store.save(next);
        data = next;
        return Optional.of(new Result(ResultType.VALID, feedback));
    }

    public synchronized List<Score> top(String guildId, int limit) {
        return data.scores.getOrDefault(guildId, java.util.Map.of()).entrySet().stream()
                .map(entry -> new Score(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingInt(Score::points).reversed()
                        .thenComparing(Score::userId))
                .limit(limit)
                .toList();
    }

    private String validate(GameState game, String word, String userId) {
        if (!WordDictionary.isTwoSyllableWord(word)) {
            return "Từ phải gồm đúng 2 tiếng, cách nhau bằng một dấu cách.";
        }
        if (!dictionary.contains(word)) {
            return "Từ này chưa có trong từ điển.";
        }
        if (game.lastUserId != null && game.lastUserId.equals(userId)) {
            return "Bạn không thể đi hai lượt liên tiếp.";
        }
        if (game.usedWords.contains(word)) {
            return "Từ này đã được dùng trong ván hiện tại.";
        }
        String[] previous = game.currentWord.split(" ");
        String[] submitted = word.split(" ");
        if (!previous[previous.length - 1].equals(submitted[0])) {
            return "Từ mới phải bắt đầu bằng tiếng cuối của từ trước: **"
                    + previous[previous.length - 1] + "**.";
        }
        return null;
    }

    private GameState newGame() {
        GameState game = new GameState();
        game.currentWord = dictionary.randomWord();
        game.usedWords.add(game.currentWord);
        return game;
    }

    private static String lastSyllable(String word) {
        return word.substring(word.indexOf(' ') + 1);
    }

    public enum ResultType {
        VALID,
        INVALID,
        NOT_STARTED,
        FINISHED
    }

    public record Result(ResultType type, String reason) {
    }

    public record Score(String userId, int points) {
    }
}
