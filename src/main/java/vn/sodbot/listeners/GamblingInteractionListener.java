package vn.sodbot.listeners;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.interactions.components.text.TextInput;
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle;
import net.dv8tion.jda.api.interactions.modals.Modal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.economy.GamblingService;

import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.Set;

public final class GamblingInteractionListener extends ListenerAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(GamblingInteractionListener.class);
    private static final String CODE_PANEL_BUTTON_ID = "sod-code-redeem-panel";
    private static final String CODE_PANEL_MODAL_ID = "sod-code-redeem-form";
    private static final String TAI_XIU_BUTTON_PREFIX = "sod-panel:taixiu:";
    private static final String BAU_CUA_BUTTON_PREFIX = "sod-panel:baucua:";
    private static final String BET_MODAL_PREFIX = "sod-bet:";
    private static final List<String> BAU_CUA_ANIMALS = List.of("bau", "cua", "tom", "ca", "ga", "nai");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final ScheduledExecutorService ROUND_SCHEDULER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "gambling-round-settlement");
        thread.setDaemon(true);
        return thread;
    });
    private static final ScheduledExecutorService TOP_SCHEDULER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "gambling-money-top-refresh");
        thread.setDaemon(true);
        return thread;
    });
    private static final ScheduledExecutorService COUNTDOWN_SCHEDULER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "gambling-round-countdown");
        thread.setDaemon(true);
        return thread;
    });
    private static final Set<String> ACTIVE_TOP_PANELS = ConcurrentHashMap.newKeySet();
    private static final Map<String, ScheduledFuture<?>> ROUND_COUNTDOWNS = new ConcurrentHashMap<>();

    private final GamblingService gambling;

    public GamblingInteractionListener(GamblingService gambling) {
        this.gambling = gambling;
    }

    @Override
    public void onReady(ReadyEvent event) {
        for (GamblingService.OpenRound round : gambling.openRounds()) {
            scheduleRoundSettlement(round, event.getJDA(), 0L);
        }
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        switch (event.getName()) {
            case "daily" -> claimDaily(event);
            case "balance" -> showBalance(event);
            case "pay" -> transfer(event);
            case "money-check" -> checkBalance(event);
            case "money-top" -> postMoneyTop(event);
            case "taixiu-panel" -> postTaiXiuPanel(event);
            case "baucua-panel" -> postBauCuaPanel(event);
            case "money-add" -> beginAdminAction(event, AdminAction.ADD_MONEY);
            case "money-cut" -> beginAdminAction(event, AdminAction.REMOVE_MONEY);
            case "money-reset" -> beginAdminAction(event, AdminAction.RESET_BALANCES);
            case "code-create" -> beginAdminAction(event, AdminAction.CREATE_CODE);
            case "code-panel" -> postCodePanel(event);
            default -> {
            }
        }
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String componentId = event.getComponentId();
        if (CODE_PANEL_BUTTON_ID.equals(componentId)) {
            event.replyModal(codeRedemptionModal())
                    .queue(null, error -> LOGGER.warn("Không thể mở hộp thoại nhập mã nhận tiền.", error));
            return;
        }
        if (event.getGuild() == null) {
            event.reply("Trò chơi chỉ dùng trong server.").setEphemeral(true).queue();
            return;
        }
        if (componentId.startsWith(TAI_XIU_BUTTON_PREFIX)) {
            String choice = componentId.substring(TAI_XIU_BUTTON_PREFIX.length());
            if (choice.equals("tai") || choice.equals("xiu")) {
                openBetModal(event, "taixiu", choice);
            } else {
                replyEphemeral(event, "Nút Tài Xỉu không hợp lệ. Hãy dùng panel mới nhất.");
            }
            return;
        }
        if (componentId.startsWith(BAU_CUA_BUTTON_PREFIX)) {
            String animal = componentId.substring(BAU_CUA_BUTTON_PREFIX.length());
            if (BAU_CUA_ANIMALS.contains(animal)) {
                openBetModal(event, "baucua", animal);
            } else {
                replyEphemeral(event, "Nút Bầu Cua không hợp lệ. Hãy dùng panel mới nhất.");
            }
        }
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent event) {
        String modalId = event.getModalId();
        if (modalId.startsWith(BET_MODAL_PREFIX)) {
            handleBetModal(event, modalId);
            return;
        }
        if (CODE_PANEL_MODAL_ID.equals(modalId)) {
            redeemCodeFromPanel(event);
        }
    }

    private void claimDaily(SlashCommandInteractionEvent event) {
        if (!requireGuild(event)) {
            return;
        }
        try {
            GamblingService.DailyResult result = gambling.claimDaily(event.getUser().getId());
            if (!result.claimed()) {
                event.reply("Bạn đã nhận tiền hôm nay rồi. Có thể nhận lại sau **"
                                + DATE_FORMAT.format(result.nextClaimDate()) + "**.\n"
                                + "Số dư hiện tại: **" + formatMoney(result.balance()) + "**.")
                        .queue();
                return;
            }
            event.reply("🎁 Bạn nhận được **" + formatMoney(result.amount()) + "** tiền gambling hôm nay!\n"
                            + "Số dư hiện tại: **" + formatMoney(result.balance()) + "**.")
                    .queue();
            LOGGER.info("Nhận daily: guild={}, user={}, amount={}.",
                    event.getGuild().getName(), event.getUser().getId(), result.amount());
            sendDm(event.getJDA(), event.getUser().getId(),
                    "Bạn vừa nhận **" + formatMoney(result.amount()) + "** từ `/daily`.\n"
                            + "Số dư hiện tại: **" + formatMoney(result.balance()) + "**.");
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu khoản nhận tiền hằng ngày của {}.", event.getUser().getId(), exception);
            replyEphemeral(event, "Không lưu được số dư. Hãy thử lại sau.");
        } catch (ArithmeticException exception) {
            LOGGER.warn("Số dư vượt giới hạn khi nhận tiền hằng ngày cho {}.", event.getUser().getId(), exception);
            replyEphemeral(event, "Số dư đã vượt giới hạn lưu trữ.");
        }
    }

    private void showBalance(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        var option = event.getOption("user");
        User target = option == null ? event.getUser() : option.getAsUser();
        event.reply("💰 Số dư của " + target.getAsMention() + ": **"
                        + formatMoney(gambling.balance(target.getId())) + "**.")
                .setEphemeral(true).queue();
    }

    private void checkBalance(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        User target = event.getOption("user").getAsUser();
        event.reply("💰 Số dư của " + target.getAsMention() + ": **"
                        + formatMoney(gambling.balance(target.getId())) + "**.")
                .setEphemeral(true).queue();
    }

    private void postMoneyTop(SlashCommandInteractionEvent event) {
        if (!requireGuild(event)) {
            return;
        }
        event.deferReply().queue(hook -> {
            TextChannel channel = event.getGuild().getTextChannelById(event.getChannel().getId());
            if (channel == null) {
                hook.editOriginal("Lệnh này phải dùng trong kênh văn bản.")
                        .queue(null, error -> LOGGER.warn("Không thể báo lỗi lệnh money-top.", error));
                return;
            }
            var embed = buildMoneyTopEmbed();
            channel.sendMessageEmbeds(embed).queue(message -> {
                hook.editOriginal("Đã đăng bảng top tiền. Bảng sẽ tự chỉnh sửa sau mỗi 5 phút.")
                        .queue(null, error -> LOGGER.warn("Không thể xác nhận bảng top tiền.", error));
                scheduleTopRefresh(event.getJDA(), event.getGuild().getId(), channel.getId(), message.getId());
            }, error -> {
                LOGGER.warn("Không thể đăng bảng top tiền.", error);
                hook.editOriginal("Không thể đăng bảng top tiền.")
                        .queue(null, ignored -> { });
            });
        });
    }

    private EmbedBuilder moneyTopEmbedBuilder() {
        return new EmbedBuilder()
                .setColor(java.awt.Color.decode("#F5B301"))
                .setTitle("🏆 Top người sở hữu nhiều tiền nhất")
                .setFooter("SOD Gambling · Tự cập nhật mỗi 5 phút");
    }

    private net.dv8tion.jda.api.entities.MessageEmbed buildMoneyTopEmbed() {
        List<GamblingService.BalanceEntry> entries = gambling.topBalances(10);
        if (entries.isEmpty()) {
            return moneyTopEmbedBuilder()
                    .setDescription("Chưa có người chơi nào sở hữu tiền.")
                    .build();
        }
        StringBuilder description = new StringBuilder();
        for (int index = 0; index < entries.size(); index++) {
            GamblingService.BalanceEntry entry = entries.get(index);
            description.append(index + 1).append(". <@").append(entry.userId()).append("> — **")
                    .append(formatMoney(entry.balance())).append("**\n");
        }
        return moneyTopEmbedBuilder().setDescription(description.toString()).build();
    }

    private void scheduleTopRefresh(JDA jda, String guildId, String channelId, String messageId) {
        String key = guildId + ":" + channelId + ":" + messageId;
        if (!ACTIVE_TOP_PANELS.add(key)) {
            return;
        }
        TOP_SCHEDULER.schedule(() -> refreshTopPanel(jda, guildId, channelId, messageId),
                5, TimeUnit.MINUTES);
    }

    private void refreshTopPanel(JDA jda, String guildId, String channelId, String messageId) {
        String key = guildId + ":" + channelId + ":" + messageId;
        TextChannel channel = jda.getTextChannelById(channelId);
        if (channel == null) {
            ACTIVE_TOP_PANELS.remove(key);
            return;
        }
        channel.editMessageEmbedsById(messageId, buildMoneyTopEmbed())
                .setAllowedMentions(List.of())
                .queue(
                        ignored -> TOP_SCHEDULER.schedule(
                                () -> refreshTopPanel(jda, guildId, channelId, messageId),
                                5, TimeUnit.MINUTES),
                        error -> {
                            LOGGER.warn("Không thể tự cập nhật bảng top tiền {}.", messageId, error);
                            ACTIVE_TOP_PANELS.remove(key);
                        });
    }

    private void transfer(SlashCommandInteractionEvent event) {
        if (!requireGuild(event)) {
            return;
        }
        User recipient = event.getOption("user").getAsUser();
        long amount = event.getOption("amount").getAsLong();
        if (recipient.isBot()) {
            replyEphemeral(event, "Không thể chuyển tiền cho bot.");
            return;
        }
        if (recipient.getId().equals(event.getUser().getId())) {
            replyEphemeral(event, "Bạn không thể chuyển tiền cho chính mình.");
            return;
        }
        if (amount <= 0 || amount > GamblingService.MAX_AMOUNT) {
            replyEphemeral(event, "Số tiền phải từ 1 đến 1.000.000.000.000.");
            return;
        }

        try {
            if (!gambling.transfer(event.getUser().getId(), recipient.getId(), amount)) {
                replyEphemeral(event, "Số dư của bạn không đủ để chuyển khoản này.");
                return;
            }
            event.reply("💸 Đã chuyển **" + formatMoney(amount) + "** cho " + recipient.getAsMention()
                            + ". Số dư còn lại: **" + formatMoney(gambling.balance(event.getUser().getId())) + "**.")
                    .queue();
            LOGGER.info("Chuyển tiền: guild={}, from={}, to={}, amount={}.",
                    event.getGuild().getName(), event.getUser().getId(), recipient.getId(), amount);
            sendDm(event.getJDA(), event.getUser().getId(),
                    "Bạn vừa chuyển **" + formatMoney(amount) + "** cho " + recipient.getEffectiveName() + ".\n"
                            + "Số dư còn lại: **"
                            + formatMoney(gambling.balance(event.getUser().getId())) + "**.");
            sendDm(event.getJDA(), recipient.getId(),
                    "Bạn vừa nhận **" + formatMoney(amount) + "** từ " + event.getUser().getEffectiveName() + ".\n"
                            + "Số dư hiện tại: **" + formatMoney(gambling.balance(recipient.getId())) + "**.");
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu giao dịch chuyển tiền từ {}.", event.getUser().getId(), exception);
            replyEphemeral(event, "Không lưu được giao dịch. Số dư chưa thay đổi.");
        } catch (ArithmeticException exception) {
            LOGGER.warn("Giao dịch chuyển tiền vượt giới hạn số dư.", exception);
            replyEphemeral(event, "Số dư người nhận vượt giới hạn lưu trữ; giao dịch chưa được thực hiện.");
        }
    }

    private void postTaiXiuPanel(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        event.replyEmbeds(new EmbedBuilder()
                        .setColor(java.awt.Color.decode("#F5B301"))
                        .setTitle("🎲 Bàn Tài Xỉu")
                        .setDescription("Chọn **Tài** hoặc **Xỉu**, sau đó nhập số tiền cược.\n"
                                + "Cược tối thiểu **10.000** · Bộ ba đồng số tính là thua.")
                        .setFooter("SOD Gambling · Vòng mới · Hãy đặt cược")
                        .build())
                .addActionRow(
                        Button.success(TAI_XIU_BUTTON_PREFIX + "tai", "🔺 Tài"),
                        Button.danger(TAI_XIU_BUTTON_PREFIX + "xiu", "🔻 Xỉu"))
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể đăng panel Tài Xỉu.", error));
    }

    private void postBauCuaPanel(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        event.replyEmbeds(new EmbedBuilder()
                        .setColor(java.awt.Color.decode("#F5B301"))
                        .setTitle("🎲 Bàn Bầu Cua")
                        .setDescription("Chọn một mặt muốn cược rồi nhập số tiền.\n"
                                + "Cược tối thiểu **10.000** · Tiền lời bằng tiền cược nhân số mặt trùng.")
                        .setFooter("SOD Gambling · Vòng mới · Hãy đặt cược")
                        .build())
                .addActionRow(
                        Button.secondary(BAU_CUA_BUTTON_PREFIX + "bau", "🥒 Bầu"),
                        Button.secondary(BAU_CUA_BUTTON_PREFIX + "cua", "🦀 Cua"),
                        Button.secondary(BAU_CUA_BUTTON_PREFIX + "tom", "🦐 Tôm"))
                .addActionRow(
                        Button.secondary(BAU_CUA_BUTTON_PREFIX + "ca", "🐟 Cá"),
                        Button.secondary(BAU_CUA_BUTTON_PREFIX + "ga", "🐓 Gà"),
                        Button.secondary(BAU_CUA_BUTTON_PREFIX + "nai", "🦌 Nai"))
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể đăng panel Bầu Cua.", error));
    }

    private void openBetModal(ButtonInteractionEvent event, String game, String choice) {
        String label = game.equals("taixiu")
                ? choice.equals("tai") ? "Tài" : "Xỉu"
                : GamblingService.animalLabel(choice);
        TextInput amount = TextInput.create("amount", "Số tiền cược", TextInputStyle.SHORT)
                .setPlaceholder("Ví dụ: 10000")
                .setRequired(true)
                .setMinLength(1)
                .setMaxLength(20)
                .build();
        event.replyModal(Modal.create(BET_MODAL_PREFIX + game + ":" + choice + ":" + event.getMessageId(),
                                "Cược " + label)
                        .addActionRow(amount)
                        .build())
                .queue(
                        ignored -> LOGGER.debug("Đã mở form cược game={}, choice={}, user={}.",
                                game, choice, event.getUser().getId()),
                        error -> {
                            LOGGER.error("Không thể mở form cược game={}, choice={}, user={}, panel={}.",
                                    game, choice, event.getUser().getId(), event.getMessageId(), error);
                            event.reply("Bot không mở được form cược. Hãy thử lại; nếu lỗi tiếp diễn, báo Admin.")
                                    .setEphemeral(true)
                                    .queue(
                                            ignored -> { },
                                            replyError -> LOGGER.warn("Không thể báo lỗi mở form cược cho user {}.",
                                                    event.getUser().getId(), replyError));
                        });
    }

    private void handleBetModal(ModalInteractionEvent event, String modalId) {
        if (event.getGuild() == null) {
            replyEphemeral(event, "Trò chơi chỉ dùng trong server.");
            return;
        }
        String[] parts = modalId.split(":", -1);
        if (parts.length != 4) {
            replyEphemeral(event, "Form cược không hợp lệ. Hãy bấm lại nút trên panel.");
            return;
        }

        String input = event.getValue("amount").getAsString().trim();
        if (!input.matches("(?:\\d{1,3}(?:[.,]\\d{3})+|\\d{1,15})")) {
            replyEphemeral(event, "Số tiền phải là số nguyên, ví dụ `10000` hoặc `10.000`.");
            return;
        }

        long bet;
        try {
            bet = Long.parseLong(input.replace(".", "").replace(",", ""));
        } catch (NumberFormatException exception) {
            replyEphemeral(event, "Số tiền cược không hợp lệ.");
            return;
        }

        switch (parts[1]) {
            case "taixiu" -> {
                if (!parts[2].equals("tai") && !parts[2].equals("xiu")) {
                    replyEphemeral(event, "Lựa chọn Tài Xỉu không hợp lệ.");
                    return;
                }
                placeBet(event, parts[1], parts[3], parts[2], bet);
            }
            case "baucua" -> {
                if (!BAU_CUA_ANIMALS.contains(parts[2])) {
                    replyEphemeral(event, "Lựa chọn Bầu Cua không hợp lệ.");
                    return;
                }
                placeBet(event, parts[1], parts[3], parts[2], bet);
            }
            default -> replyEphemeral(event, "Không xác định được trò chơi.");
        }
    }

    private void placeBet(ModalInteractionEvent event, String game, String panelMessageId, String choice, long bet) {
        try {
            GamblingService.BetPlacement placement = gambling.placeBet(
                    game,
                    panelMessageId,
                    event.getGuild().getId(),
                    event.getChannel().getId(),
                    event.getUser().getId(),
                    bet,
                    choice);
            if (!placement.accepted()) {
                if (placement.round() != null) {
                    scheduleRoundSettlement(placement.round(), event.getJDA(), 0L);
                }
                replyEphemeral(event, placement.error());
                return;
            }
            if (placement.roundStarted()) {
                scheduleRoundSettlement(placement.round(), event.getJDA(), 0L);
            }

            long remainingSeconds = Math.max(1L,
                    (placement.round().closesAtEpochMillis() - System.currentTimeMillis() + 999L) / 1000L);
            String selected = game.equals("taixiu")
                    ? choice.toUpperCase(Locale.ROOT)
                    : GamblingService.animalLabel(choice);
            LOGGER.info("Đặt cược: guild={}, game={}, user={}, choice={}, amount={}, players={}.",
                    event.getGuild().getName(), game, event.getUser().getId(), selected,
                    placement.amount(), placement.playerCount());
            event.reply("✅ Đã nhận cược **" + formatMoney(placement.amount()) + "** vào **" + selected + "**.\n"
                            + "Vòng này có **" + placement.playerCount() + "** người; kết quả chung sẽ công bố sau tối đa **"
                            + remainingSeconds + " giây**.\n"
                            + "Số dư còn lại: **" + formatMoney(placement.balance()) + "**.")
                    .setEphemeral(true)
                    .queue();
        } catch (IllegalArgumentException exception) {
            replyEphemeral(event, exception.getMessage());
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu cược {} của {}.", game, event.getUser().getId(), exception);
            replyEphemeral(event, "Không lưu được cược. Số dư chưa thay đổi.");
        } catch (ArithmeticException exception) {
            LOGGER.warn("Không thể xử lý số tiền cược {} của {}.", game, event.getUser().getId(), exception);
            replyEphemeral(event, "Số tiền vượt giới hạn lưu trữ; cược chưa được ghi nhận.");
        }
    }

    private void scheduleRoundSettlement(GamblingService.OpenRound round, JDA jda, long extraDelayMillis) {
        long untilClose = Math.max(0L, round.closesAtEpochMillis() - System.currentTimeMillis());
        startRoundCountdown(round, jda);
        ROUND_SCHEDULER.schedule(
                () -> settleAndAnnounce(round, jda),
                untilClose + extraDelayMillis + 100L,
                TimeUnit.MILLISECONDS);
    }

    private void startRoundCountdown(GamblingService.OpenRound round, JDA jda) {
        String key = round.key() + ":" + round.roundId();
        if (ROUND_COUNTDOWNS.containsKey(key)) {
            return;
        }
        ScheduledFuture<?> future = COUNTDOWN_SCHEDULER.scheduleAtFixedRate(
                () -> refreshRoundCountdown(round, jda, key),
                0L, 1L, TimeUnit.SECONDS);
        ROUND_COUNTDOWNS.put(key, future);
    }

    private void refreshRoundCountdown(GamblingService.OpenRound round, JDA jda, String key) {
        long remainingMillis = round.closesAtEpochMillis() - System.currentTimeMillis();
        if (remainingMillis <= 0L) {
            stopRoundCountdown(key);
            return;
        }
        long remainingSeconds = (remainingMillis + 999L) / 1000L;
        TextChannel channel = jda.getTextChannelById(round.channelId());
        if (channel == null) {
            stopRoundCountdown(key);
            return;
        }
        String title = round.game().equals("taixiu") ? "🎲 Bàn Tài Xỉu" : "🎲 Bàn Bầu Cua";
        String description = round.game().equals("taixiu")
                ? "Chọn **Tài** hoặc **Xỉu**, sau đó nhập số tiền cược.\n"
                    + "Cược tối thiểu **10.000** · Bộ ba đồng số tính là thua."
                : "Chọn một mặt muốn cược rồi nhập số tiền.\n"
                    + "Cược tối thiểu **10.000** · Tiền lời bằng tiền cược nhân số mặt trùng.";
        var countdownEmbed = new EmbedBuilder()
                .setColor(java.awt.Color.decode("#F5B301"))
                .setTitle(title)
                .setDescription(description)
                .setFooter("SOD Gambling · Còn " + remainingSeconds + " giây để cược")
                .build();
        channel.editMessageEmbedsById(round.panelMessageId(), countdownEmbed)
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể cập nhật đếm ngược trên panel {}.",
                                round.panelMessageId(), error));
    }

    private void stopRoundCountdown(String key) {
        ScheduledFuture<?> future = ROUND_COUNTDOWNS.remove(key);
        if (future != null) {
            future.cancel(false);
        }
    }

    private void settleAndAnnounce(GamblingService.OpenRound round, JDA jda) {
        stopRoundCountdown(round.key() + ":" + round.roundId());
        try {
            gambling.settleRound(round.key(), round.roundId())
                    .ifPresent(result -> publishRoundResult(result, jda));
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu kết quả vòng cược {}.", round.roundId(), exception);
            scheduleRoundSettlement(round, jda, 5_000L);
        } catch (ArithmeticException exception) {
            LOGGER.error("Không thể cộng tiền thắng vòng cược {} do vượt giới hạn.", round.roundId(), exception);
            updatePanelNotice(round, jda,
                    "⚠️ Vòng cược chưa thể quyết toán do số dư vượt giới hạn lưu trữ. Vui lòng liên hệ Admin.");
        }
    }

    private void publishRoundResult(GamblingService.RoundResult result, JDA jda) {
        LOGGER.info("Kết quả game: guild={}, game={}, round={}, players={}, result={}.",
                result.guildId(), result.game(), result.roundId(), result.bets().size(),
                result.game().equals("taixiu")
                        ? String.join("-", result.dice()) + " (" + result.outcome() + ")"
                        : result.dice().stream().map(GamblingService::animalLabel).toList());
        TextChannel channel = jda.getTextChannelById(result.channelId());
        if (channel == null) {
            LOGGER.error("Không tìm thấy kênh {} để công bố vòng cược {}.", result.channelId(), result.roundId());
            return;
        }

        String header;
        String title;
        if (result.game().equals("taixiu")) {
            String outcome = result.triple()
                    ? "Bộ ba đồng số — tất cả cửa thua."
                    : "Kết quả: **" + result.outcome().toUpperCase(Locale.ROOT) + "**.";
            title = "🎲 Bàn Tài Xỉu · Kết quả vòng";
            header = "Xúc xắc: **" + String.join(" · ", result.dice()) + "** (tổng **"
                    + result.total() + "**). " + outcome + "\n\n";
        } else {
            List<String> rolled = result.dice().stream().map(GamblingService::animalLabel).toList();
            title = "🎲 Bàn Bầu Cua · Kết quả vòng";
            header = "Kết quả: **" + String.join(" · ", rolled) + "**\n\n";
        }

        StringBuilder description = new StringBuilder(header);
        int displayedBets = 0;
        for (int index = 0; index < result.bets().size(); index++) {
            GamblingService.BetOutcome bet = result.bets().get(index);
            String choice = result.game().equals("taixiu")
                    ? bet.choice().toUpperCase(Locale.ROOT)
                    : GamblingService.animalLabel(bet.choice());
            String row = "<@" + bet.userId() + "> · **" + choice + "** · cược **"
                    + formatMoney(bet.amount()) + "** · "
                    + (bet.won() ? "thắng **+" + formatMoney(bet.profit()) + "**"
                    : "thua **-" + formatMoney(bet.amount()) + "**")
                    + " · số dư **" + formatMoney(bet.balance()) + "**\n";
            if (bet.won()) {
                sendDm(jda, bet.userId(),
                        "Bạn đã THẮNG " + (result.game().equals("taixiu") ? "Tài Xỉu" : "Bầu Cua") + ".\n"
                                + "Tiền thắng: **+" + formatMoney(bet.profit()) + "**\n"
                                + "Số dư hiện tại: **" + formatMoney(bet.balance()) + "**.");
            } else {
                sendDm(jda, bet.userId(),
                        "Bạn đã THUA " + (result.game().equals("taixiu") ? "Tài Xỉu" : "Bầu Cua") + ".\n"
                                + "Tiền mất: **-" + formatMoney(bet.amount()) + "**\n"
                                + "Số dư hiện tại: **" + formatMoney(bet.balance()) + "**.");
            }
            if (description.length() + row.length() > 3_850) {
                description.append("\n… và ").append(result.bets().size() - index)
                        .append(" người chơi khác.");
                break;
            }
            description.append(row);
            displayedBets++;
        }
        if (result.bets().isEmpty()) {
            description.append("Vòng không có cược.");
        } else if (displayedBets == result.bets().size()) {
            description.append("\nChọn nút bên dưới để cược vòng tiếp theo.");
        }
        var resultEmbed = new EmbedBuilder()
                .setColor(java.awt.Color.decode("#F5B301"))
                .setTitle(title)
                .setDescription(description.toString())
                .setFooter("SOD Gambling · kết quả được cập nhật ngay trên panel")
                .build();
        channel.editMessageEmbedsById(result.panelMessageId(), resultEmbed)
                .setAllowedMentions(List.of())
                .queue(
                        ignored -> ROUND_SCHEDULER.schedule(
                                () -> restoreBettingPanel(result, jda),
                                5L, TimeUnit.SECONDS),
                        error -> {
                            LOGGER.warn("Không thể cập nhật kết quả vòng cược {} trên panel {}.",
                                    result.roundId(), result.panelMessageId(), error);
                            ROUND_SCHEDULER.schedule(
                                    () -> restoreBettingPanel(result, jda),
                                    5L, TimeUnit.SECONDS);
                        });
    }

    private void restoreBettingPanel(GamblingService.RoundResult result, JDA jda) {
        TextChannel channel = jda.getTextChannelById(result.channelId());
        if (channel == null) {
            LOGGER.error("Không tìm thấy kênh {} để mở lại panel cược.", result.channelId());
            return;
        }
        String title = result.game().equals("taixiu") ? "🎲 Bàn Tài Xỉu" : "🎲 Bàn Bầu Cua";
        String description = result.game().equals("taixiu")
                ? "Chọn **Tài** hoặc **Xỉu**, sau đó nhập số tiền cược.\n"
                    + "Cược tối thiểu **10.000** · Bộ ba đồng số tính là thua."
                : "Chọn một mặt muốn cược rồi nhập số tiền.\n"
                    + "Cược tối thiểu **10.000** · Tiền lời bằng tiền cược nhân số mặt trùng.";
        var panelEmbed = new EmbedBuilder()
                .setColor(java.awt.Color.decode("#F5B301"))
                .setTitle(title)
                .setDescription(description)
                .setFooter("SOD Gambling · Vòng mới · Hãy đặt cược")
                .build();
        channel.editMessageEmbedsById(result.panelMessageId(), panelEmbed)
                .setAllowedMentions(List.of())
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể mở lại panel cược {} sau kết quả.",
                                result.panelMessageId(), error));
    }

    private void updatePanelNotice(GamblingService.OpenRound round, JDA jda, String notice) {
        TextChannel channel = jda.getTextChannelById(round.channelId());
        if (channel == null) {
            LOGGER.error("Không tìm thấy kênh {} để cập nhật panel vòng cược {}.",
                    round.channelId(), round.roundId());
            return;
        }
        var noticeEmbed = new EmbedBuilder()
                .setColor(java.awt.Color.RED)
                .setTitle(round.game().equals("taixiu") ? "🎲 Bàn Tài Xỉu" : "🎲 Bàn Bầu Cua")
                .setDescription(notice)
                .setFooter("SOD Gambling")
                .build();
        channel.editMessageEmbedsById(round.panelMessageId(), noticeEmbed)
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể cập nhật thông báo lỗi trên panel {}.",
                                round.panelMessageId(), error));
    }

    private void beginAdminAction(SlashCommandInteractionEvent event, AdminAction action) {
        if (!requireAdmin(event)) {
            return;
        }
        PendingAction pending = switch (action) {
            case ADD_MONEY, REMOVE_MONEY -> new PendingAction(action,
                    event.getOption("user").getAsUser().getId(), event.getOption("amount").getAsLong(),
                    0, null);
            case RESET_BALANCES -> new PendingAction(action, null, 0L, 0, null);
            case CREATE_CODE -> {
                var code = event.getOption("code");
                yield new PendingAction(action, null,
                        event.getOption("amount").getAsLong(), event.getOption("uses").getAsInt(),
                        code == null ? null : code.getAsString());
            }
        };
        try {
            executeAdminAction(event, pending);
        } catch (IllegalArgumentException exception) {
            replyEphemeral(event, exception.getMessage());
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu thao tác quản trị tiền gambling.", exception);
            replyEphemeral(event, "Không lưu được dữ liệu. Thao tác chưa được áp dụng.");
        } catch (ArithmeticException exception) {
            LOGGER.warn("Số dư vượt giới hạn khi thực hiện thao tác gambling.", exception);
            replyEphemeral(event, "Số tiền vượt giới hạn lưu trữ; thao tác chưa được áp dụng.");
        }
    }

    private void postCodePanel(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        event.replyEmbeds(new EmbedBuilder()
                        .setColor(java.awt.Color.decode("#F5B301"))
                        .setTitle("🎁 Nhập mã nhận tiền")
                        .setDescription("Nhấn nút bên dưới để nhập mã nhận tiền.\n"
                                + "Mỗi mã chỉ dùng được một lần cho mỗi tài khoản.")
                        .setFooter("SOD Gambling")
                        .build())
                .addActionRow(Button.primary(CODE_PANEL_BUTTON_ID, "🎟️ Nhập mã"))
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể đăng panel nhập mã nhận tiền.", error));
    }

    private void beginCodeRedemption(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        event.replyModal(codeRedemptionModal())
                .queue(null, error -> LOGGER.warn("Không thể mở hộp thoại nhập mã nhận tiền.", error));
    }

    private static Modal codeRedemptionModal() {
        TextInput code = TextInput.create("code", "Mã nhận tiền", TextInputStyle.SHORT)
                .setPlaceholder("Nhập mã được Admin tạo")
                .setRequired(true)
                .setMinLength(3)
                .setMaxLength(32)
                .build();
        return Modal.create(CODE_PANEL_MODAL_ID, "Nhập mã nhận tiền")
                .addActionRow(code)
                .build();
    }

    private void redeemCodeFromPanel(ModalInteractionEvent event) {
        try {
            GamblingService.Redemption result =
                    gambling.redeemCode(event.getValue("code").getAsString(), event.getUser().getId());
            if (!result.accepted()) {
                replyEphemeral(event, result.error());
                return;
            }
            replyEphemeral(event, "Đã nhận **" + formatMoney(result.amount()) + "** từ mã **`"
                    + result.code() + "`**. Số dư mới: **" + formatMoney(result.balance()) + "**.");
            sendDm(event.getJDA(), event.getUser().getId(),
                    "Bạn vừa nhận **" + formatMoney(result.amount()) + "** từ mã `" + result.code() + "`.\n"
                            + "Số dư mới: **" + formatMoney(result.balance()) + "**.");
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu lượt nhập mã của {}.", event.getUser().getId(), exception);
            replyEphemeral(event, "Không lưu được giao dịch; mã chưa được sử dụng.");
        } catch (ArithmeticException exception) {
            LOGGER.warn("Số dư vượt giới hạn khi nhập mã của {}.", event.getUser().getId(), exception);
            replyEphemeral(event, "Số dư vượt giới hạn; mã chưa được sử dụng.");
        }
    }

    private void executeAdminAction(SlashCommandInteractionEvent event, PendingAction pending) throws IOException {
        switch (pending.action()) {
            case ADD_MONEY -> {
                gambling.addMoney(pending.targetId(), pending.amount());
                replyEphemeral(event, "Đã cộng **" + formatMoney(pending.amount()) + "** cho <@"
                        + pending.targetId() + ">. Số dư mới: **"
                        + formatMoney(gambling.balance(pending.targetId())) + "**.");
                sendDm(event.getJDA(), pending.targetId(),
                        "Admin vừa cộng **+" + formatMoney(pending.amount()) + "** vào ví của bạn.\n"
                                + "Số dư mới: **" + formatMoney(gambling.balance(pending.targetId())) + "**.");
            }
            case REMOVE_MONEY -> {
                if (!gambling.removeMoney(pending.targetId(), pending.amount())) {
                    replyEphemeral(event, "Người chơi không có đủ số dư để trừ khoản này.");
                    return;
                }
                replyEphemeral(event, "Đã trừ **" + formatMoney(pending.amount()) + "** của <@"
                        + pending.targetId() + ">. Số dư mới: **"
                        + formatMoney(gambling.balance(pending.targetId())) + "**.");
                sendDm(event.getJDA(), pending.targetId(),
                        "Admin vừa trừ **-" + formatMoney(pending.amount()) + "** khỏi ví của bạn.\n"
                                + "Số dư mới: **" + formatMoney(gambling.balance(pending.targetId())) + "**.");
            }
            case RESET_BALANCES -> replyEphemeral(event,
                    "Đã reset số dư của **" + gambling.resetAllBalances() + "** người chơi. "
                            + "Các vòng cược đang mở đã bị hủy; lượt nhận tiền hằng ngày và mã quà chưa dùng được giữ nguyên.");
            case CREATE_CODE -> {
                GamblingService.Code code = gambling.createCode(
                        pending.code(), pending.amount(), pending.uses(), event.getUser().getId());
                replyEphemeral(event, "Đã tạo mã **`" + code.code() + "`** — "
                        + formatMoney(code.amount()) + ", dùng tối đa **" + code.maxUses() + "** lượt.");
            }
        }
    }

    private boolean requireGuild(SlashCommandInteractionEvent event) {
        if (event.getGuild() == null) {
            replyEphemeral(event, "Lệnh này chỉ dùng trong server.");
            return false;
        }
        return true;
    }

    private boolean requireAdmin(SlashCommandInteractionEvent event) {
        if (!requireGuild(event)) {
            return false;
        }
        if (!isAdmin(event)) {
            replyEphemeral(event, "Lệnh này chỉ dành cho quản trị viên (Administrator).");
            return false;
        }
        return true;
    }

    private boolean isAdmin(SlashCommandInteractionEvent event) {
        return event.getMember() != null && event.getMember().hasPermission(Permission.ADMINISTRATOR);
    }

    private static String formatMoney(long amount) {
        return java.text.NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(amount);
    }

    private static void sendDm(JDA jda, String userId, String message) {
        jda.retrieveUserById(userId).queue(
                user -> user.openPrivateChannel().queue(
                        channel -> channel.sendMessage(message)
                                .setAllowedMentions(List.of())
                                .queue(null, error -> LOGGER.warn("Không thể gửi DM cho người dùng {}.", userId, error)),
                        error -> LOGGER.warn("Không thể mở DM với người dùng {}.", userId, error)),
                error -> LOGGER.warn("Không thể tìm người dùng {} để gửi DM.", userId, error));
    }

    private static void replyEphemeral(SlashCommandInteractionEvent event, String message) {
        event.reply(message).setEphemeral(true).queue();
    }

    private static void replyEphemeral(ModalInteractionEvent event, String message) {
        event.reply(message).setEphemeral(true).queue();
    }

    private static void replyEphemeral(ButtonInteractionEvent event, String message) {
        event.reply(message).setEphemeral(true).queue();
    }

    private enum AdminAction {
        ADD_MONEY,
        REMOVE_MONEY,
        RESET_BALANCES,
        CREATE_CODE
    }

    private record PendingAction(
            AdminAction action,
            String targetId,
            long amount,
            int uses,
            String code) {
    }
}
