package vn.sodbot.listeners;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.tickets.TicketService;

import java.awt.Color;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class TicketInteractionListener extends ListenerAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(TicketInteractionListener.class);
    private static final String DELETE_BUTTON_ID = "sod-ticket-delete";
    private static final String DELETE_CONFIRM_PREFIX = "sod-ticket-delete-confirm:";
    private static final String DELETE_CANCEL_ID = "sod-ticket-delete-cancel";
    private static final String TICKET_TYPE_BUTTON_PREFIX = "sod-ticket-type:";
    private static final DateTimeFormatter VIETNAM_TIME = DateTimeFormatter
            .ofPattern("EEEE, dd/MM/yyyy • HH:mm:ss 'UTC+7'", Locale.forLanguageTag("vi"))
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final TicketService tickets;

    public TicketInteractionListener(TicketService tickets) {
        this.tickets = tickets;
    }

    @Override
    public void onStringSelectInteraction(StringSelectInteractionEvent event) {
        if (!event.getComponentId().equals("sod-ticket-type")) {
            return;
        }
        if (event.getGuild() == null || event.getMember() == null) {
            event.reply("Panel ticket chỉ dùng trong server.").setEphemeral(true).queue();
            return;
        }

        event.deferReply(true).queue(hook -> tickets.openTicket(
                event.getGuild(),
                event.getMember(),
                event.getValues().get(0),
                channel -> hook.sendMessage("✅ Đã mở ticket riêng: " + channel.getAsMention())
                        .queue(null, error -> LOGGER.warn("Không thể gửi xác nhận tạo ticket.", error)),
                channel -> hook.sendMessage("Bạn đang có ticket đang mở: " + channel.getAsMention()
                                + ". Hãy đóng ticket đó trước khi mở ticket mới.")
                        .queue(null, error -> LOGGER.warn("Không thể báo ticket đang mở.", error)),
                error -> {
                    LOGGER.warn("Không thể tạo ticket.", error);
                    hook.sendMessage("❌ Bot không tạo được ticket. Hãy báo Admin kiểm tra quyền **Manage Channels** "
                                    + "và role quản lý trong `config.json`.")
                            .queue(null, replyError -> LOGGER.warn("Không thể báo lỗi tạo ticket.", replyError));
                }), error -> LOGGER.warn("Không thể xác nhận thao tác tạo ticket.", error));
    }

    private void openTicketFromButton(ButtonInteractionEvent event, String type) {
        if (event.getGuild() == null || event.getMember() == null) {
            event.reply("Panel ticket chỉ dùng trong server.").setEphemeral(true).queue();
            return;
        }
        if (!type.equals("partner") && !type.equals("support") && !type.equals("feedback")) {
            event.reply("Loại ticket không hợp lệ.").setEphemeral(true).queue();
            return;
        }

        event.deferReply(true).queue(hook -> tickets.openTicket(
                event.getGuild(),
                event.getMember(),
                type,
                channel -> hook.sendMessage("✅ Đã mở ticket riêng: " + channel.getAsMention())
                        .queue(null, error -> LOGGER.warn("Không thể gửi xác nhận tạo ticket.", error)),
                channel -> hook.sendMessage("Bạn đang có ticket đang mở: " + channel.getAsMention()
                                + ". Hãy đóng ticket đó trước khi mở ticket mới.")
                        .queue(null, error -> LOGGER.warn("Không thể báo ticket đang mở.", error)),
                error -> {
                    LOGGER.warn("Không thể tạo ticket.", error);
                    hook.sendMessage("❌ Bot không tạo được ticket. Hãy báo Admin kiểm tra quyền **Manage Channels** "
                                    + "và role quản lý trong `config.json`.")
                            .queue(null, replyError -> LOGGER.warn("Không thể báo lỗi tạo ticket.", replyError));
                }), error -> LOGGER.warn("Không thể xác nhận thao tác tạo ticket.", error));
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String componentId = event.getComponentId();
        if (componentId.startsWith(TICKET_TYPE_BUTTON_PREFIX)) {
            openTicketFromButton(event, componentId.substring(TICKET_TYPE_BUTTON_PREFIX.length()));
            return;
        }
        if (componentId.equals(DELETE_BUTTON_ID)) {
            confirmDelete(event);
            return;
        }
        if (componentId.startsWith(DELETE_CONFIRM_PREFIX)) {
            deleteClosedTicket(event, componentId.substring(DELETE_CONFIRM_PREFIX.length()));
            return;
        }
        if (componentId.equals(DELETE_CANCEL_ID)) {
            event.reply("Đã hủy thao tác xóa ticket.").setEphemeral(true).queue();
            return;
        }

        boolean currentButton = componentId.equals(TicketService.closeButtonId());
        boolean legacyButton = componentId.equals("close_ticket") || componentId.equals("ticket_close");
        if (!currentButton && !legacyButton) {
            return;
        }
        if (!(event.getChannel() instanceof TextChannel channel)
                || event.getGuild() == null
                || event.getMember() == null) {
            event.reply("Không tìm thấy ticket hợp lệ.").setEphemeral(true).queue();
            return;
        }
        boolean managedTicket = tickets.isTicketChannel(channel);
        boolean legacyTicket = legacyButton && !managedTicket;
        if (!managedTicket && !legacyTicket) {
            event.reply("Không tìm thấy ticket hợp lệ.").setEphemeral(true).queue();
            return;
        }
        if ((managedTicket && tickets.isClosed(channel)) || channel.getName().startsWith("closed-")) {
            event.reply("Ticket này đã được đóng rồi.").setEphemeral(true).queue();
            return;
        }
        boolean owner = managedTicket
                ? tickets.isTicketOwner(channel, event.getUser().getId())
                : tickets.isLegacyTicketOwner(channel, event.getMember());
        if (!owner && !tickets.isStaff(event.getMember())) {
            event.reply("Chỉ người tạo ticket, Admin hoặc quản lý mới có thể đóng ticket này.")
                    .setEphemeral(true).queue();
            return;
        }

        event.deferReply(true).queue(hook -> {
            Runnable onClosed = () -> {
                event.getMessage().editMessageComponents()
                        .setActionRow(Button.secondary("sod-ticket-closed", "Ticket đã đóng").asDisabled())
                        .queue(null, error -> LOGGER.debug("Không thể cập nhật nút đóng ticket.", error));
                String closedAt = tickets.getClosedAt(channel) == null
                        ? "Không xác định"
                        : VIETNAM_TIME.format(tickets.getClosedAt(channel));
                channel.sendMessageEmbeds(new EmbedBuilder()
                                .setColor(Color.decode("#5865F2"))
                                .setTitle("🔒 Ticket đã đóng")
                                .setDescription("Ticket đã được chuyển vào khu vực lưu trữ.")
                                .addField("Đóng bởi", event.getUser().getEffectiveName(), true)
                                .addField("Thời gian (Việt Nam)", closedAt, true)
                                .setFooter("Kênh được giữ lại để xem lịch sử.")
                                .build())
                        .setActionRow(Button.danger(DELETE_BUTTON_ID, "🗑️ Xóa ticket vĩnh viễn"))
                                .queue(ignored -> { },
                                        error -> LOGGER.warn("Không thể gửi thông báo đóng ticket.", error));
                hook.sendMessage("✅ Ticket đã được đóng. Kênh được lưu lại trong category ticket.")
                        .queue(null, error -> LOGGER.warn("Không thể xác nhận đóng ticket.", error));
            };
            var onFailure = (java.util.function.Consumer<Throwable>) error -> {
                LOGGER.warn("Không thể đóng ticket {}.", channel.getId(), error);
                String reason = error instanceof IllegalStateException && error.getMessage() != null
                        ? error.getMessage()
                        : "Hãy kiểm tra quyền bot trong category lưu trữ rồi thử lại.";
                hook.sendMessage("Không đóng được ticket. " + reason)
                        .queue(null, replyError -> LOGGER.warn("Không thể báo lỗi đóng ticket.", replyError));
            };
            if (managedTicket) {
                tickets.closeTicket(channel, onClosed, onFailure);
            } else {
                tickets.closeLegacyTicket(channel, onClosed, onFailure);
            }
        },
                error -> {
                    LOGGER.warn("Không thể xác nhận thao tác đóng ticket.", error);
                });
    }

    private void confirmDelete(ButtonInteractionEvent event) {
                if (!(event.getChannel() instanceof TextChannel channel)
                        || event.getMember() == null
                        || !tickets.isClosedTicket(channel)
                        || !tickets.isInClosedCategory(channel)) {
                    event.reply("Chỉ có thể xóa ticket đã đóng trong khu vực lưu trữ.")
                            .setEphemeral(true).queue();
                    return;
                }
                if (!tickets.isStaff(event.getMember())) {
                    event.reply("Chỉ Admin hoặc quản lý mới được xóa ticket vĩnh viễn.")
                            .setEphemeral(true).queue();
                    return;
                }
                event.reply("⚠️ Xóa ticket này vĩnh viễn? Nội dung trong kênh sẽ không thể khôi phục.")
                        .addActionRow(
                                Button.danger(DELETE_CONFIRM_PREFIX + channel.getId(), "Xóa vĩnh viễn"),
                                Button.secondary(DELETE_CANCEL_ID, "Hủy"))
                        .setEphemeral(true)
                        .queue();
    }

    private void deleteClosedTicket(ButtonInteractionEvent event, String expectedChannelId) {
                if (!(event.getChannel() instanceof TextChannel channel)
                        || event.getMember() == null
                        || !channel.getId().equals(expectedChannelId)
                        || !tickets.isClosedTicket(channel)
                        || !tickets.isInClosedCategory(channel)) {
                    event.reply("Ticket không hợp lệ hoặc đã được xóa.").setEphemeral(true).queue();
                    return;
                }
                if (!tickets.isStaff(event.getMember())) {
                    event.reply("Chỉ Admin hoặc quản lý mới được xóa ticket vĩnh viễn.")
                            .setEphemeral(true).queue();
                    return;
                }
                event.deferReply(true).queue(hook -> channel.delete().queue(
                        ignored -> hook.editOriginal("🗑️ Ticket đã được xóa vĩnh viễn.")
                                .queue(null, error -> LOGGER.debug("Không thể xác nhận xóa ticket {}.", channel.getId())),
                        error -> {
                            LOGGER.warn("Không thể xóa ticket {}.", channel.getId(), error);
                            hook.editOriginal("Không xóa được ticket. Hãy kiểm tra quyền **Manage Channels**.")
                                    .queue(null, replyError -> LOGGER.warn("Không thể báo lỗi xóa ticket.", replyError));
                        }), error -> LOGGER.warn("Không thể xác nhận thao tác xóa ticket.", error));
    }
}
