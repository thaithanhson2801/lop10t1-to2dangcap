package vn.sodbot.commands;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.interactions.components.text.TextInput;
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle;
import net.dv8tion.jda.api.interactions.modals.Modal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.config.BotConfig;
import vn.sodbot.config.EnvLoader;
import vn.sodbot.economy.GamblingService;
import vn.sodbot.game.WordChainGameService;
import vn.sodbot.server.ServerLayoutResetService;
import vn.sodbot.tickets.TicketService;

import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SlashCommandListener extends ListenerAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(SlashCommandListener.class);
    private static final Color GREEN = Color.decode("#00FF66");
    private static final int MAX_TOTAL_EMBED_LENGTH = 6000;
    private static final DateTimeFormatter VIETNAM_TIME = DateTimeFormatter
            .ofPattern("EEEE, dd/MM/yyyy • HH:mm:ss 'UTC+7'", Locale.forLanguageTag("vi"))
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final BotConfig config;
    private final WordChainGameService game;
    private final TicketService tickets;
    private final ServerLayoutResetService serverLayoutReset;
    private final GamblingService gambling;

    private static final String SERVER_RESET_MODAL_ID = "sod-server-reset";
    private static final String SERVER_RESET_PASSWORD_ID = "password";
    private static final String SERVER_RESET_CONFIRM_ID = "confirmation";

    public SlashCommandListener(
            BotConfig config,
            WordChainGameService game,
            TicketService tickets,
            ServerLayoutResetService serverLayoutReset,
            GamblingService gambling) {
        this.config = config;
        this.game = game;
        this.tickets = tickets;
        this.serverLayoutReset = serverLayoutReset;
        this.gambling = gambling;
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        switch (event.getName()) {
            case "rules" -> postRules(event);
            case "ruleslucemc" -> postLuceMcRules(event);
            case "noitu-setup" -> setupGame(event);
            case "noitu-reset" -> resetGame(event);
            case "noitu-top" -> showLeaderboard(event);
            case "deleteall-adminonlyuse" -> requestServerLayoutReset(event);
            case "say" -> say(event);
            case "ticket-panel" -> postTicketPanel(event);
            case "readonly-channels-setup" -> setupReadOnlyChannels(event);
            case "ticket-closed-list" -> listClosedTickets(event);
            case "balance", "daily", "pay", "money-check", "money-top",
                    "taixiu-panel", "baucua-panel",
                    "money-add", "money-cut", "money-reset",
                    "code-create", "code-panel" -> { }
            default -> LOGGER.warn("Nhận được slash command không được xử lý: {}", event.getName());
        }
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent event) {
        if (!event.getModalId().equals(SERVER_RESET_MODAL_ID)) {
            return;
        }
        if (event.getGuild() == null || event.getMember() == null
                || !event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
            event.reply("Chỉ Administrator mới có thể xác nhận thao tác này.")
                    .setEphemeral(true).queue();
            return;
        }
        Guild guild = event.getGuild();

        String confirmation = event.getValue(SERVER_RESET_CONFIRM_ID).getAsString().trim();
        if (!confirmation.equals("XOA")) {
            event.reply("Bạn chưa nhập đúng nội dung xác nhận `XOA`. Không có dữ liệu nào bị xóa.")
                    .setEphemeral(true).queue();
            return;
        }

        String configuredPassword;
        try {
            configuredPassword = EnvLoader.require("DELETEALL_PASSWORD");
        } catch (IOException | IllegalStateException exception) {
            LOGGER.error("Không đọc được cấu hình mật khẩu xóa/dựng lại server.", exception);
            event.reply("Bot chưa được cấu hình `DELETEALL_PASSWORD`; thao tác đã bị hủy.")
                    .setEphemeral(true).queue();
            return;
        }

        String submittedPassword = event.getValue(SERVER_RESET_PASSWORD_ID).getAsString();
        if (!MessageDigest.isEqual(
                configuredPassword.getBytes(StandardCharsets.UTF_8),
                submittedPassword.getBytes(StandardCharsets.UTF_8))) {
            event.reply("Mật khẩu không chính xác. Không có dữ liệu nào bị xóa.")
                    .setEphemeral(true).queue();
            return;
        }

        if (!botCanRebuildServer(guild)) {
            event.reply("Bot cần quyền **Manage Channels** và **Manage Roles** trước khi xóa/dựng lại server.")
                    .setEphemeral(true).queue();
            return;
        }
        event.deferReply(true).queue(hook -> {
            if (!gambling.beginGuildMaintenance(guild.getId())) {
                hook.sendMessage("Server đang có vòng cược chưa quyết toán hoặc đang bảo trì. "
                                + "Hãy chờ hoàn tất rồi chạy lại lệnh.")
                        .queue(null, sendError -> LOGGER.warn("Không thể báo server đang bận.", sendError));
                return;
            }
            try {
                serverLayoutReset.rebuild(guild).whenComplete((result, error) -> {
                    if (error != null) {
                        gambling.endGuildMaintenance(guild.getId());
                        LOGGER.error("Không thể dựng lại cấu trúc server {}.", guild.getId(), error);
                        hook.sendMessage("Không thể bắt đầu quá trình dựng lại server. Hãy kiểm tra log của bot.")
                                .queue(null, sendError -> LOGGER.warn(
                                        "Không thể báo lỗi dựng lại server.", sendError));
                        return;
                    }

                    List<String> failures = new ArrayList<>(result.failures());
                    if (result.wordChainChannelId() != null) {
                        try {
                            game.configureChannel(guild.getId(), result.wordChainChannelId());
                        } catch (IOException exception) {
                            LOGGER.error("Không thể gắn trò nối từ vào kênh mới tại server {}.",
                                    guild.getId(), exception);
                            failures.add("Không thể lưu kênh nối từ mới vào dữ liệu trò chơi.");
                        }
                    } else {
                        failures.add("Không tìm thấy kênh chat-chung mới; nối từ chưa được cấu hình lại.");
                    }
                    if (result.ticketCategoryId() != null && result.ticketClosedCategoryId() != null) {
                        try {
                            config.updateTicketCategories(
                                    Path.of("config.json"),
                                    result.ticketCategoryId(),
                                    result.ticketClosedCategoryId());
                        } catch (IOException exception) {
                            LOGGER.error("Không thể cập nhật category ticket sau khi dựng lại server {}.",
                                    guild.getId(), exception);
                            failures.add("Không thể cập nhật cấu hình category ticket.");
                        }
                    } else {
                        failures.add("Không tìm thấy category ticket mới; ticket chưa được cấu hình lại.");
                    }
                    gambling.endGuildMaintenance(guild.getId());

                    StringBuilder message = new StringBuilder();
                    if (failures.isEmpty()) {
                        message.append("✅ Đã xóa cấu trúc cũ và dựng lại bố cục server.");
                    } else {
                        LOGGER.warn("Dựng lại server {} hoàn tất một phần: {} lỗi.",
                                guild.getId(), failures.size());
                        message.append("⚠️ Quá trình chỉ hoàn tất một phần; hãy kiểm tra quyền của bot và log.");
                    }
                    message.append("\nKênh xóa: **").append(result.deletedChannels())
                            .append("** · Danh mục xóa: **").append(result.deletedCategories())
                            .append("** · Role xóa: **").append(result.deletedRoles())
                            .append("** · Role bị giữ do thứ bậc: **").append(result.skippedRoles())
                            .append("**\nDanh mục tạo: **").append(result.createdCategories())
                            .append("** · Kênh tạo: **").append(result.createdChannels()).append("**")
                            .append("\n`@everyone`, role của bot và role tích hợp được giữ lại.")
                            .append("\nĐã chuyển nối từ sang `chat-chung`; ticket dùng category mới.")
                            .append("\nHãy đăng lại panel ticket/Tài Xỉu/Bầu Cua nếu cần.");
                    if (!failures.isEmpty()) {
                        failures.stream().limit(3)
                                .forEach(failure -> message.append("\n• ").append(failure));
                        if (failures.size() > 3) {
                            message.append("\n• Và còn ").append(failures.size() - 3).append(" lỗi khác; xem log.");
                        }
                    }
                    hook.sendMessage(message.toString())
                            .queue(null, sendError -> LOGGER.warn(
                                    "Không thể gửi kết quả dựng lại server.", sendError));
                });
            } catch (RuntimeException error) {
                gambling.endGuildMaintenance(guild.getId());
                LOGGER.error("Không thể khởi chạy quá trình dựng lại server {}.", guild.getId(), error);
                hook.sendMessage("Không thể bắt đầu quá trình dựng lại server. Hãy kiểm tra log của bot.")
                        .queue(null, sendError -> LOGGER.warn("Không thể báo lỗi dựng lại server.", sendError));
            }
        }, error -> LOGGER.warn("Không thể xác nhận yêu cầu dựng lại server.", error));
    }

    private void requestServerLayoutReset(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        try {
            EnvLoader.require("DELETEALL_PASSWORD");
        } catch (IOException | IllegalStateException exception) {
            LOGGER.error("Chưa cấu hình mật khẩu cho lệnh xóa/dựng lại server.", exception);
            event.reply("Lệnh này chưa sẵn sàng. Admin cần đặt `DELETEALL_PASSWORD` trong môi trường chạy bot.")
                    .setEphemeral(true).queue();
            return;
        }
        if (!botCanRebuildServer(event.getGuild())) {
            event.reply("Bot cần quyền **Manage Channels** và **Manage Roles** trước khi xóa/dựng lại server.")
                    .setEphemeral(true).queue();
            return;
        }

        TextInput password = TextInput.create(
                        SERVER_RESET_PASSWORD_ID, "Mật khẩu riêng", TextInputStyle.SHORT)
                .setPlaceholder("Nhập mật khẩu đã cấu hình cho bot")
                .setMinLength(1)
                .setMaxLength(128)
                .setRequired(true)
                .build();
        TextInput confirmation = TextInput.create(
                        SERVER_RESET_CONFIRM_ID, "Gõ XOA để xác nhận", TextInputStyle.SHORT)
                .setPlaceholder("XOA")
                .setMinLength(3)
                .setMaxLength(3)
                .setRequired(true)
                .build();
        event.replyModal(Modal.create(SERVER_RESET_MODAL_ID, "Xóa và dựng lại server")
                        .addActionRow(password)
                        .addActionRow(confirmation)
                        .build())
                .queue(null, error -> LOGGER.warn("Không thể mở hộp xác nhận dựng lại server.", error));
    }

    private boolean botCanRebuildServer(Guild guild) {
        return guild.getSelfMember().hasPermission(Permission.MANAGE_CHANNEL, Permission.MANAGE_ROLES);
    }

    private void listClosedTickets(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        var option = event.getOption("count");
        int limit = option == null ? 10 : option.getAsInt();
        if (limit < 1 || limit > 25) {
            event.reply("Số lượng phải từ 1 đến 25.").setEphemeral(true).queue();
            return;
        }

        try {
            List<TicketService.ClosedTicket> closedTickets =
                    tickets.closedTickets(event.getGuild(), limit);
            if (closedTickets.isEmpty()) {
                event.reply("Chưa có ticket đóng nào trong category lưu trữ.")
                        .setEphemeral(true).queue();
                return;
            }

            StringBuilder description = new StringBuilder();
            for (int index = 0; index < closedTickets.size(); index++) {
                TicketService.ClosedTicket ticket = closedTickets.get(index);
                description.append("**").append(index + 1).append(".** ")
                        .append(ticket.channel().getAsMention())
                        .append(" — **").append(ticket.type() == null ? "Ticket" : ticket.type()).append("**\n")
                        .append("Người tạo: `").append(ticket.ownerName() == null ? "Không rõ" : ticket.ownerName())
                        .append("` · Đóng: `").append(VIETNAM_TIME.format(ticket.closedAt())).append("`\n\n");
            }
            event.replyEmbeds(new EmbedBuilder()
                            .setColor(GREEN)
                            .setTitle("🗂️ Ticket đã đóng")
                            .setDescription(description.toString())
                            .setFooter("Sắp xếp từ cũ nhất đến mới nhất • " + closedTickets.size() + " ticket")
                            .build())
                    .setEphemeral(true)
                    .queue();
        } catch (IllegalStateException exception) {
            LOGGER.warn("Không thể liệt kê ticket đã đóng.", exception);
            event.reply("Không tìm thấy category lưu trữ. Kiểm tra `ticketClosedCategoryId` trong `config.json`.")
                    .setEphemeral(true).queue();
        }
    }

    private void postTicketPanel(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        event.replyEmbeds(new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("🎫 Trung tâm hỗ trợ")
                        .setDescription("Chọn đúng mục bên dưới để mở một kênh riêng với đội ngũ quản lý.\n\n"
                                + "🤝 **Partner** — hợp tác, partnership\n"
                                + "🛟 **Hỗ trợ** — cần trợ giúp hoặc báo sự cố\n"
                                + "💡 **Khác – Ý kiến** — góp ý và yêu cầu khác\n\n"
                                + "Kênh ticket chỉ hiển thị với bạn và đội ngũ phụ trách.")
                        .setFooter(config.getServerName() + " • Ticket System")
                        .build())
                .addActionRow(
                        Button.primary("sod-ticket-type:partner", "🤝 Partner"),
                        Button.primary("sod-ticket-type:support", "🛟 Hỗ trợ"),
                        Button.primary("sod-ticket-type:feedback", "💡 Khác – Ý kiến"))
                .queue(
                        ignored -> { },
                        error -> LOGGER.warn("Không thể gửi panel ticket.", error));
    }

    private void setupReadOnlyChannels(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        Guild guild = event.getGuild();
        if (!guild.getSelfMember().hasPermission(Permission.MANAGE_ROLES)) {
            event.reply("Bot cần quyền **Manage Roles** để thay đổi quyền xem và gửi tin trong kênh.")
                    .setEphemeral(true).queue();
            return;
        }

        event.deferReply(true).queue(hook ->
                serverLayoutReset.configureReadOnlyChannels(guild).whenComplete((result, error) -> {
                    if (error != null) {
                        LOGGER.error("Không thể đặt quyền chỉ xem tại server {}.", guild.getId(), error);
                        hook.sendMessage("Không thể cập nhật quyền kênh. Hãy kiểm tra quyền bot và log.")
                                .queue(null, sendError -> LOGGER.warn(
                                        "Không thể báo lỗi cập nhật quyền kênh.", sendError));
                        return;
                    }

                    StringBuilder message = new StringBuilder()
                            .append("Đã đặt chế độ chỉ xem cho **")
                            .append(result.configuredChannels())
                            .append("** kênh. Thành viên vẫn xem và thả reaction được; Admin và bot vẫn đăng tin.");
                    if (!result.missingChannels().isEmpty()) {
                        message.append("\nKhông tìm thấy: ")
                                .append(String.join(", ", result.missingChannels()))
                                .append('.');
                    }
                    if (!result.failures().isEmpty()) {
                        message.append("\nLỗi cập nhật:");
                        result.failures().stream().limit(5)
                                .forEach(failure -> message.append("\n• ").append(failure));
                        if (result.failures().size() > 5) {
                            message.append("\n• Còn ").append(result.failures().size() - 5).append(" lỗi khác.");
                        }
                    }
                    hook.sendMessage(message.toString())
                            .queue(null, sendError -> LOGGER.warn(
                                    "Không thể gửi kết quả cập nhật quyền kênh.", sendError));
                }),
                error -> LOGGER.warn("Không thể bắt đầu cập nhật quyền kênh.", error));
    }

    private void say(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        var option = event.getOption("text");
        if (option == null) {
            event.reply("Hãy nhập nội dung cần gửi.").setEphemeral(true).queue();
            return;
        }

        String text = option.getAsString();
        if (text.isBlank()) {
            event.reply("Nội dung không được để trống.").setEphemeral(true).queue();
            return;
        }
        if (text.length() > 2000) {
            event.reply("Tin nhắn vượt quá giới hạn 2.000 ký tự của Discord.")
                    .setEphemeral(true).queue();
            return;
        }

        event.deferReply(true).queue(hook -> event.getChannel()
                .sendMessage(text)
                .setAllowedMentions(List.of())
                .queue(
                        ignored -> hook.editOriginal("Bot đã gửi tin nhắn vào kênh này.")
                                .queue(null, error -> LOGGER.warn("Không thể xác nhận lệnh /say.", error)),
                        error -> {
                            LOGGER.warn("Không thể gửi tin nhắn từ lệnh /say.", error);
                            hook.editOriginal("Bot không gửi được tin nhắn. Hãy kiểm tra quyền Send Messages.")
                                    .queue(null, editError -> LOGGER.warn("Không thể báo lỗi lệnh /say.", editError));
                        }),
                error -> LOGGER.warn("Không thể xác nhận lệnh /say.", error));
    }

    private void postRules(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        if (config.getBannerUrl() == null || config.getBannerUrl().isBlank()) {
            event.reply("Chưa cấu hình `bannerUrl` trong `config.json`.").setEphemeral(true).queue();
            return;
        }
        String description = config.getRulesMarkdown()
                .replace("[TÊN SERVER]", config.getServerName())
                .replace("[Tên Server]", config.getServerName());
        List<String> missingLinks = new ArrayList<>();
        if (!description.contains(config.getTermsUrl())) {
            missingLinks.add("[Terms of Service](" + config.getTermsUrl() + ")");
        }
        if (!description.contains(config.getPrivacyUrl())) {
            missingLinks.add("[Privacy Policy](" + config.getPrivacyUrl() + ")");
        }
        if (!missingLinks.isEmpty()) {
            description += "\n\n**Điều khoản Discord:** " + String.join(" · ", missingLinks);
        }

        List<String> pages;
        try {
            pages = splitDescription(description);
        } catch (IllegalArgumentException exception) {
            event.reply(exception.getMessage()).setEphemeral(true).queue();
            return;
        }
        int totalEmbedLength = 0;
        for (int index = 0; index < pages.size(); index++) {
            String title = index == 0 ? config.getRulesTitle() : config.getRulesTitle() + " (tiếp)";
            totalEmbedLength += title.length() + pages.get(index).length();
        }
        if (pages.size() + 1 > 10 || totalEmbedLength > MAX_TOTAL_EMBED_LENGTH) {
            event.reply("Nội dung rules vượt giới hạn tổng dung lượng embed của Discord.")
                    .setEphemeral(true).queue();
            return;
        }

        MessageEmbed banner = new EmbedBuilder()
                .setColor(GREEN)
                .setImage(config.getBannerUrl())
                .build();
        List<MessageEmbed> embeds = new ArrayList<>();
        embeds.add(banner);
        for (int index = 0; index < pages.size(); index++) {
            String title = index == 0 ? config.getRulesTitle() : config.getRulesTitle() + " (tiếp)";
            embeds.add(new EmbedBuilder()
                    .setColor(GREEN)
                    .setTitle(title)
                    .setDescription(pages.get(index))
                    .build());
        }
        event.replyEmbeds(embeds).queue(
                ignored -> { },
                error -> LOGGER.warn("Không thể gửi embed nội quy.", error));
    }

    private void postLuceMcRules(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }

        List<MessageEmbed> embeds = List.of(
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("⚡️ LUCEMC • NỘI QUY SERVER")
                        .setDescription("Nội quy áp dụng cho toàn bộ người chơi LuceMC.\n"
                                + "Mọi thành viên cần tuân thủ để giữ môi trường Minecraft công bằng, văn minh và an toàn.")
                        .setFooter(config.getServerName() + " • LuceMC Rules")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("1. Phần mềm & gian lận")
                        .setDescription("🚫 Cấm hack, cheat hoặc mod can thiệp cơ chế game:\n"
                                + "X-Ray, KillAura, Fly, Auto-Totem, Speed, Dupe...\n\n"
                                + "✅ Được phép: OptiFine, Sodium, minimap và Litematica.\n"
                                + "⚠️ Không lợi dụng bug/plugin. Khi phát hiện lỗi, hãy báo ngay cho Staff.")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("2. Xây dựng & tài sản")
                        .setDescription("• Không phá công trình, TNT, lava, nước hoặc tài sản của người khác.\n"
                                + "• Không lấy đồ trong rương; tranh chấp được xử lý bằng log máy chủ.\n"
                                + "• Giữ khoảng cách xây dựng, không chắn tầm nhìn hoặc xâm chiếm đất người khác.\n"
                                + "• Chặt cây có trồng lại, lấp hố nổ Creeper và hạn chế đào bới gây hủy cảnh quan.")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("3. Chat & ứng xử")
                        .setDescription("• Giao tiếp lịch sự, không thô tục, chửi bới, lăng mạ hoặc tranh luận chính trị.\n"
                                + "• Không spam tin nhắn, viết hoa toàn bộ, spam lệnh hoặc quảng cáo server khác.\n"
                                + "• Cấm link độc hại, lừa đảo, nội dung 18+ và quảng cáo trái phép.")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("4. PvP & giao dịch")
                        .setDescription("• PvP chỉ trong trường hợp tự nguyện.\n"
                                + "• Cấm giết người ở điểm hồi sinh, Safezone hoặc gài bẫy giết player.\n"
                                + "• Giao dịch in-game phải minh bạch, không lừa đảo tài sản.\n"
                                + "• Cấm mua bán bằng tiền thật, VNĐ, ví điện tử, thẻ cào hoặc dịch vụ cày thuê.")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("5. Hiệu năng máy chủ")
                        .setDescription("• Cấm cỗ máy Redstone Clock liên tục, piston spam hoặc thiết bị gây lag.\n"
                                + "• Không tập trung quá nhiều mob, xe, giá để giáp hoặc phễu trong cùng một chunk.\n"
                                + "• Tắt/hạn chế cơ chế không cần thiết để đảm bảo server chạy ổn định.")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("6. Staff & hỗ trợ")
                        .setDescription("• Tôn trọng Staff/QTV; không vu khống, công kích hoặc xin OP, Gamemode, Fly, vật phẩm.\n"
                                + "• Ticket chỉ dùng để báo lỗi, mất đồ hoặc tố cáo có bằng chứng rõ ràng.\n"
                                + "• Không spam ticket; không giả mạo tên, avatar hoặc danh xưng Staff.")
                        .build(),
                new EmbedBuilder()
                        .setColor(GREEN)
                        .setTitle("7. Donate & tài khoản")
                        .setDescription("**Donate:** Không bắt buộc, không hoàn tiền và không được miễn luật.\n"
                                + "Kiểm tra kỹ số tiền, quyền lợi trước thanh toán. Lỗi trùng/giao dịch hãy ticket QTV.\n\n"
                                + "**Tài khoản:** Không chia sẻ mật khẩu hoặc thông tin riêng tư.\n"
                                + "Người chủ tài khoản chịu mọi trách nhiệm, kể cả khi cho người khác mượn.")
                        .build(),
                new EmbedBuilder()
                        .setColor(java.awt.Color.decode("#FF5A5A"))
                        .setTitle("8. Xử lý vi phạm")
                        .setDescription("🟡 **Nhẹ:** nhắc nhở, cảnh cáo, cấm chat hoặc kick.\n"
                                + "🟠 **Vừa:** giam, xóa công trình, phạt tiền in-game, ban 1–14 ngày.\n"
                                + "🔴 **Nặng:** tịch thu tài sản và ban vĩnh viễn.\n"
                                + "⚠️ Dùng tài khoản phụ hoặc đổi IP để né phạt sẽ bị cấm tất cả tài khoản liên quan.")
                        .setFooter("LuceMC • Tuân thủ luật là trách nhiệm của mỗi người chơi")
                        .build()
        );

        event.replyEmbeds(embeds).queue(
                ignored -> { },
                error -> LOGGER.warn("Không thể gửi nội quy LuceMC.", error));
    }

    private List<String> splitDescription(String description) {
        List<String> pages = new ArrayList<>();
        StringBuilder page = new StringBuilder();
        for (String line : description.split("\n", -1)) {
            if (line.length() > MessageEmbed.DESCRIPTION_MAX_LENGTH) {
                throw new IllegalArgumentException("Một dòng trong nội quy dài quá giới hạn embed Discord.");
            }
            int addedLength = line.length() + (page.length() == 0 ? 0 : 1);
            if (page.length() + addedLength > MessageEmbed.DESCRIPTION_MAX_LENGTH) {
                pages.add(page.toString());
                page.setLength(0);
            }
            if (page.length() > 0) {
                page.append('\n');
            }
            page.append(line);
        }
        if (page.length() > 0) {
            pages.add(page.toString());
        }
        return pages;
    }

    private void setupGame(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        if (event.getGuild() == null) {
            event.reply("Lệnh này chỉ dùng trong server.").setEphemeral(true).queue();
            return;
        }
        var option = event.getOption("channel");
        if (option == null || !(option.getAsChannel() instanceof TextChannel channel)) {
            event.reply("Hãy chọn một kênh văn bản.").setEphemeral(true).queue();
            return;
        }
        try {
            game.configureChannel(event.getGuild().getId(), channel.getId());
            String firstWord = game.currentWord(event.getGuild().getId()).orElseThrow();
            event.reply("Đã đặt " + channel.getAsMention()
                    + " làm kênh nối từ. Từ mở đầu: **" + firstWord + "**.")
                    .setEphemeral(true).queue();
            channel.sendMessage("Ván nối từ đã sẵn sàng! Từ mở màn: **" + firstWord + "**.")
                    .queue(null, error -> LOGGER.warn("Không thể thông báo bắt đầu ván trong kênh.", error));
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu cấu hình nối từ.", exception);
            event.reply("Không lưu được cấu hình trò chơi. Kiểm tra quyền ghi vào thư mục `data`.").setEphemeral(true).queue();
        }
    }

    private void resetGame(SlashCommandInteractionEvent event) {
        if (!requireAdmin(event)) {
            return;
        }
        if (event.getGuild() == null) {
            event.reply("Lệnh này chỉ dùng trong server.").setEphemeral(true).queue();
            return;
        }
        try {
            if (!game.reset(event.getGuild().getId())) {
                event.reply("Hãy chạy /noitu-setup trước.").setEphemeral(true).queue();
                return;
            }
            var channelId = game.configuredChannel(event.getGuild().getId()).orElseThrow();
            String firstWord = game.currentWord(event.getGuild().getId()).orElseThrow();
            event.reply("Đã bắt đầu ván mới tại <#" + channelId + ">. Từ mở đầu: **" + firstWord + "**.")
                    .setEphemeral(true).queue();
            TextChannel channel = event.getGuild().getTextChannelById(channelId);
            if (channel == null) {
                LOGGER.warn("Không tìm thấy kênh nối từ {} trong server {}.", channelId, event.getGuild().getId());
                return;
            }
            channel.sendMessage("Ván nối từ đã sẵn sàng! Từ mở màn: **" + firstWord + "**.")
                    .queue(null, error -> LOGGER.warn("Không thể gửi thông báo bắt đầu ván.", error));
        } catch (IOException exception) {
            LOGGER.error("Không thể lưu trạng thái nối từ.", exception);
            event.reply("Không lưu được trạng thái trò chơi. Kiểm tra quyền ghi vào thư mục `data`.").setEphemeral(true).queue();
        }
    }

    private void showLeaderboard(SlashCommandInteractionEvent event) {
        if (event.getGuild() == null) {
            event.reply("Lệnh này chỉ dùng trong server.").setEphemeral(true).queue();
            return;
        }
        List<WordChainGameService.Score> scores = game.top(event.getGuild().getId(), 10);
        String description;
        if (scores.isEmpty()) {
            description = "Chưa có điểm nào. Hãy bắt đầu chơi nối từ!";
        } else {
            StringBuilder lines = new StringBuilder();
            for (int index = 0; index < scores.size(); index++) {
                WordChainGameService.Score score = scores.get(index);
                lines.append(index + 1).append(". <@").append(score.userId()).append("> — **")
                        .append(score.points()).append("** điểm\n");
            }
            description = lines.toString();
        }
        event.replyEmbeds(new EmbedBuilder()
                .setColor(GREEN)
                .setTitle("Bảng xếp hạng Nối Từ")
                .setDescription(description)
                .build()).queue();
    }

    private boolean requireAdmin(SlashCommandInteractionEvent event) {
        if (event.getGuild() == null || event.getMember() == null
                || !event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
            event.reply("Lệnh này chỉ dành cho quản trị viên (Administrator).")
                    .setEphemeral(true).queue();
            return false;
        }
        return true;
    }
}
