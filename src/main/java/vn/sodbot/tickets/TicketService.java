package vn.sodbot.tickets;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Message.MentionType;
import net.dv8tion.jda.api.entities.PermissionOverride;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.Category;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.config.BotConfig;

import java.awt.Color;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class TicketService {
    private static final Logger LOGGER = LoggerFactory.getLogger(TicketService.class);
    private static final String TOPIC_PREFIX = "sod-ticket|";
    private static final String CLOSE_BUTTON_ID = "sod-ticket-close";
    private static final Color ACCENT = Color.decode("#00FF66");
    private static final EnumSet<Permission> TICKET_PERMISSIONS = EnumSet.of(
            Permission.VIEW_CHANNEL,
            Permission.MESSAGE_SEND,
            Permission.MESSAGE_HISTORY,
            Permission.MESSAGE_ATTACH_FILES,
            Permission.MESSAGE_EMBED_LINKS,
            Permission.MESSAGE_ADD_REACTION);
    private final BotConfig config;
    private final Set<String> openings = ConcurrentHashMap.newKeySet();

    public TicketService(BotConfig config) {
        this.config = config;
    }

    public void openTicket(
            Guild guild,
            Member opener,
            String selectedType,
            Consumer<TextChannel> onCreated,
            Consumer<TextChannel> onExisting,
            Consumer<Throwable> onFailure) {
        TicketType type = TicketType.fromId(selectedType);
        if (type == null) {
            onFailure.accept(new IllegalArgumentException("Loại ticket không hợp lệ."));
            return;
        }

        String openingKey = guild.getId() + ":" + opener.getId();
        if (!openings.add(openingKey)) {
            onFailure.accept(new IllegalStateException("Đang tạo ticket cho bạn, vui lòng chờ một chút."));
            return;
        }

        try {
            TextChannel existing = findOpenTicket(guild, opener.getId());
            if (existing != null) {
                openings.remove(openingKey);
                onExisting.accept(existing);
                return;
            }

            List<Role> managerRoles = resolveManagerRoles(guild);
            String openerName = sanitizeTopic(opener.getEffectiveName());
            String topic = TOPIC_PREFIX + "owner=" + opener.getId()
                    + "|ownerName=" + openerName
                    + "|type=" + type.id
                    + "|status=open";
            String channelName = type.channelPrefix + "-" + slug(opener.getEffectiveName());

            String categoryId = config.getTicketCategoryId();
            Category category = categoryId.isBlank() ? null : guild.getCategoryById(categoryId);
            if (category == null) {
                category = guild.getCategoriesByName("Tickets", true).stream().findFirst().orElse(null);
            }
            var action = (category == null
                    ? guild.createTextChannel(channelName)
                    : guild.createTextChannel(channelName, category))
                    .setTopic(topic)
                    .addPermissionOverride(guild.getPublicRole(), null, EnumSet.of(Permission.VIEW_CHANNEL))
                    .addPermissionOverride(opener, TICKET_PERMISSIONS, null)
                    .addPermissionOverride(guild.getSelfMember(), TICKET_PERMISSIONS, null);
            for (Role role : managerRoles) {
                action.addPermissionOverride(role, TICKET_PERMISSIONS, null);
            }

            action.queue(channel -> {
                openings.remove(openingKey);
                sendWelcome(channel, opener, type, managerRoles);
                onCreated.accept(channel);
            }, error -> {
                openings.remove(openingKey);
                onFailure.accept(error);
            });
        } catch (RuntimeException error) {
            openings.remove(openingKey);
            onFailure.accept(error);
        }
    }

    public boolean isStaff(Member member) {
        return member.hasPermission(Permission.ADMINISTRATOR)
                || member.getRoles().stream().anyMatch(role -> config.getTicketManagerRoleIds().contains(role.getId()));
    }

    public boolean isTicketChannel(TextChannel channel) {
        return channel.getTopic() != null && channel.getTopic().startsWith(TOPIC_PREFIX);
    }

    public boolean isTicketOwner(TextChannel channel, String userId) {
        String ownerId = topicValue(channel, "owner");
        return userId.equals(ownerId);
    }

    public boolean isLegacyTicketOwner(TextChannel channel, Member member) {
        String topic = channel.getTopic();
        if (topic != null && topic.startsWith("ticket:")) {
            String[] parts = topic.split(":", 3);
            if (parts.length > 1 && member.getId().equals(parts[1])) {
                return true;
            }
        }

        PermissionOverride override = channel.getPermissionOverride(member);
        return override != null
                && override.isMemberOverride()
                && override.getAllowed().contains(Permission.VIEW_CHANNEL)
                && override.getAllowed().contains(Permission.MESSAGE_SEND);
    }

    public boolean isClosedTicket(TextChannel channel) {
        return isTicketChannel(channel) && "closed".equals(topicValue(channel, "status"));
    }

    public Instant getClosedAt(TextChannel channel) {
        String value = topicValue(channel, "closedAt");
        return value == null ? null : Instant.parse(value);
    }

    public boolean isClosed(TextChannel channel) {
        return "closed".equals(topicValue(channel, "status"));
    }

    public void closeTicket(TextChannel channel, Runnable onClosed, Consumer<Throwable> onFailure) {
        if (!isTicketChannel(channel) || isClosed(channel)) {
            onFailure.accept(new IllegalStateException("Ticket này không tồn tại hoặc đã đóng."));
            return;
        }

        String ownerId = topicValue(channel, "owner");
        finishClose(channel, ownerId, onClosed, onFailure);
    }

    public void closeLegacyTicket(TextChannel channel, Runnable onClosed, Consumer<Throwable> onFailure) {
        if (channel.getName().startsWith("closed-")) {
            onFailure.accept(new IllegalStateException("Ticket này đã được đóng."));
            return;
        }

        String ownerId = legacyTicketOwnerId(channel);
        String topic = TOPIC_PREFIX + "owner=" + (ownerId == null ? "unknown" : ownerId)
                + "|ownerName=" + sanitizeTopic(legacyOwnerName(channel, ownerId))
                + "|type=" + sanitizeTopic(legacyTicketType(channel))
                + "|status=open";
        channel.getManager().setTopic(topic).queue(
                ignored -> finishClose(channel, ownerId, onClosed, onFailure),
                onFailure);
    }

    public List<ClosedTicket> closedTickets(Guild guild, int limit) {
        Category category = requireClosedCategory(guild);
        return guild.getTextChannels().stream()
                .filter(channel -> channel.getParentCategory() != null
                        && channel.getParentCategory().getId().equals(category.getId()))
                .filter(this::isClosedTicket)
                .map(channel -> {
                    String closedAt = topicValue(channel, "closedAt");
                    try {
                        return new ClosedTicket(
                                channel,
                                topicValue(channel, "ownerName"),
                                topicValue(channel, "type"),
                                Instant.parse(closedAt));
                    } catch (RuntimeException error) {
                        LOGGER.warn("Skipping closed ticket {} with invalid closedAt metadata.", channel.getId(), error);
                        return null;
                    }
                })
                .filter(ticket -> ticket != null)
                .sorted(Comparator.comparing(ClosedTicket::closedAt))
                .limit(limit)
                .toList();
    }

    public boolean isInClosedCategory(TextChannel channel) {
        String categoryId = config.getTicketClosedCategoryId();
        return channel.getParentCategory() != null
                && ((!categoryId.isBlank()
                        && channel.getParentCategory().getId().equals(categoryId))
                        || channel.getParentCategory().getName().equalsIgnoreCase("Tickets-Closed"));
    }

    public void ensureGuildCategories(Guild guild, Runnable onReady) {
        if (!guild.getSelfMember().hasPermission(Permission.MANAGE_CHANNEL)) {
            LOGGER.warn("Bot thiếu quyền Manage Channels tại server {}.", guild.getName());
            onReady.run();
            return;
        }
        ensureCategory(guild, "Tickets", config.getTicketCategoryId(),
                ignored -> ensureCategory(guild, "Tickets-Closed", config.getTicketClosedCategoryId(),
                        ignoredClosed -> onReady.run()));
    }

    private void ensureCategory(Guild guild, String name, String configuredId, Consumer<Category> onReady) {
        Category configured = configuredId.isBlank() ? null : guild.getCategoryById(configuredId);
        if (configured != null) {
            onReady.accept(configured);
            return;
        }
        Category existing = guild.getCategoriesByName(name, true).stream().findFirst().orElse(null);
        if (existing != null) {
            onReady.accept(existing);
            return;
        }
        guild.createCategory(name).queue(
                created -> {
                    LOGGER.info("Đã tạo category {} tại server {}.", name, guild.getName());
                    onReady.accept(created);
                },
                error -> {
                    LOGGER.warn("Không thể tạo category {} tại server {}.", name, guild.getName(), error);
                    onReady.accept(null);
                });
    }

    public void movePreviouslyClosedTickets(Guild guild) {
        List<TextChannel> closedChannels = guild.getTextChannels().stream()
                .filter(channel -> channel.getName().startsWith("closed-") || isClosedTicket(channel))
                .filter(channel -> !isInClosedCategory(channel))
                .toList();
        if (closedChannels.isEmpty()) {
            return;
        }

        Category category;
        try {
            category = requireClosedCategory(guild);
        } catch (RuntimeException error) {
            LOGGER.warn("Có {} ticket cũ cần lưu trữ ở server {}, nhưng chưa có category Tickets-Closed.",
                    closedChannels.size(), guild.getName());
            return;
        }

        for (TextChannel channel : closedChannels) {
            channel.getManager().setParent(category).queue(
                    ignored -> LOGGER.info("Đã chuyển ticket đã đóng {} vào category lưu trữ.", channel.getName()),
                    error -> LOGGER.warn("Không thể chuyển ticket đã đóng {} vào category lưu trữ.",
                            channel.getName(), error));
        }
    }

    public record ClosedTicket(TextChannel channel, String ownerName, String type, Instant closedAt) {
    }

    private void finishClose(TextChannel channel, String ownerId, Runnable onClosed, Consumer<Throwable> onFailure) {
        Category category;
        try {
            category = requireClosedCategory(channel.getGuild());
        } catch (RuntimeException error) {
            onFailure.accept(error);
            return;
        }

        String closedName = channel.getName().startsWith("closed-")
                ? channel.getName()
                : "closed-" + channel.getName();
        if (closedName.length() > 100) {
            closedName = closedName.substring(0, 100);
        }
        String closedTopic = updateTopic(
                updateTopic(channel.getTopic(), "status", "closed"),
                "closedAt",
                Instant.now().toString());
        channel.getManager()
                .setName(closedName)
                .setParent(category)
                .setTopic(closedTopic)
                .queue(ignored -> revokeOwnerAccess(channel, ownerId, onClosed, onFailure), onFailure);
    }

    private void revokeOwnerAccess(
            TextChannel channel, String ownerId, Runnable onClosed, Consumer<Throwable> onFailure) {
        if (ownerId == null || ownerId.equals("unknown")) {
            onClosed.run();
            return;
        }
        channel.getGuild().retrieveMemberById(ownerId).queue(member ->
                channel.upsertPermissionOverride(member)
                        .deny(Permission.VIEW_CHANNEL)
                        .queue(ignored -> onClosed.run(), onFailure),
                error -> {
                    LOGGER.debug("Could not retrieve ticket owner {} while closing channel {}.",
                            ownerId, channel.getId(), error);
                    onClosed.run();
                });
    }

    private Category requireClosedCategory(Guild guild) {
        String categoryId = config.getTicketClosedCategoryId();
        Category category = categoryId.isBlank() ? null : guild.getCategoryById(categoryId);
        if (category == null) {
            category = guild.getCategoriesByName("Tickets-Closed", true).stream().findFirst().orElse(null);
        }
        if (category == null) {
            throw new IllegalStateException("Không tìm thấy category lưu trữ ticket trong server "
                    + guild.getName() + ". Bot cần quyền Manage Channels.");
        }
        return category;
    }

    private String legacyTicketOwnerId(TextChannel channel) {
        String topic = channel.getTopic();
        if (topic != null && topic.startsWith("ticket:")) {
            String[] parts = topic.split(":", 3);
            if (parts.length > 1 && parts[1].matches("\\d{17,20}")) {
                return parts[1];
            }
        }
        return channel.getMemberPermissionOverrides().stream()
                .filter(override -> override.getAllowed().contains(Permission.VIEW_CHANNEL)
                        && override.getAllowed().contains(Permission.MESSAGE_SEND))
                .map(PermissionOverride::getPermissionHolder)
                .filter(Member.class::isInstance)
                .map(Member.class::cast)
                .map(Member::getId)
                .findFirst()
                .orElse(null);
    }

    private String legacyOwnerName(TextChannel channel, String ownerId) {
        if (ownerId == null) {
            return "Không xác định";
        }
        Member member = channel.getGuild().getMemberById(ownerId);
        return member == null ? ownerId : member.getEffectiveName();
    }

    private String legacyTicketType(TextChannel channel) {
        String topic = channel.getTopic();
        if (topic != null && topic.contains(":type:")) {
            return topic.substring(topic.indexOf(":type:") + 6).split(":", 2)[0];
        }
        return "legacy";
    }

    private static String updateTopic(String topic, String key, String value) {
        String current = topic == null || topic.isBlank() ? TOPIC_PREFIX + "legacy=true" : topic;
        String[] parts = current.split("\\|", -1);
        StringBuilder updated = new StringBuilder(parts[0]);
        boolean replaced = false;
        for (int index = 1; index < parts.length; index++) {
            updated.append('|');
            if (parts[index].startsWith(key + "=")) {
                updated.append(key).append('=').append(value);
                replaced = true;
            } else {
                updated.append(parts[index]);
            }
        }
        if (!replaced) {
            updated.append('|').append(key).append('=').append(value);
        }
        return updated.toString();
    }

    public MessageEmbed createTicketEmbed(Member opener, TicketType type) {
        return new EmbedBuilder()
                .setColor(ACCENT)
                .setTitle(type.emoji + " Ticket • " + type.label)
                .setDescription("Chào " + opener.getAsMention() + "! Đội ngũ phụ trách sẽ phản hồi tại đây.\n\n"
                        + "Để được hỗ trợ nhanh hơn, vui lòng mô tả rõ yêu cầu và gửi kèm ảnh hoặc thông tin liên quan.\n\n"
                        + "Khi đã xong, nhấn **Đóng ticket** ở bên dưới.")
                .addField("Người tạo", opener.getEffectiveName() + " (`" + opener.getId() + "`)", true)
                .addField("Nội dung", type.label, true)
                .setFooter(config.getServerName() + " • Ticket riêng tư")
                .setTimestamp(Instant.now())
                .build();
    }

    public static String closeButtonId() {
        return CLOSE_BUTTON_ID;
    }

    public List<String> managerRoleIds() {
        return config.getTicketManagerRoleIds();
    }

    private void sendWelcome(TextChannel channel, Member opener, TicketType type, List<Role> managerRoles) {
        StringBuilder mentions = new StringBuilder(opener.getAsMention());
        for (Role role : managerRoles) {
            mentions.append(' ').append(role.getAsMention());
        }
        channel.sendMessage(mentions.toString())
                .setAllowedMentions(EnumSet.of(MentionType.USER, MentionType.ROLE))
                .addEmbeds(createTicketEmbed(opener, type))
                .setActionRow(Button.danger(CLOSE_BUTTON_ID, "🔒 Đóng ticket"))
                .queue(
                        ignored -> LOGGER.info("Tạo ticket: guild={}, type={}, owner={}, channel={}.",
                                channel.getGuild().getName(), type.id, opener.getId(), channel.getName()),
                        error -> LOGGER.warn("Ticket {} created but welcome message failed.", channel.getId(), error));
    }

    private List<Role> resolveManagerRoles(Guild guild) {
        List<Role> roles = new ArrayList<>();
        for (String roleId : config.getTicketManagerRoleIds()) {
            Role role = guild.getRoleById(roleId);
            if (role == null) {
                LOGGER.debug("Không tìm thấy role quản lý {} trong server {}.", roleId, guild.getName());
                continue;
            }
            roles.add(role);
        }
        return roles;
    }

    private TextChannel findOpenTicket(Guild guild, String ownerId) {
        return guild.getTextChannels().stream()
                .filter(this::isTicketChannel)
                .filter(channel -> ownerId.equals(topicValue(channel, "owner")))
                .filter(channel -> !isClosed(channel))
                .findFirst()
                .orElse(null);
    }

    private static String topicValue(TextChannel channel, String key) {
        String topic = channel.getTopic();
        if (topic == null) {
            return null;
        }
        String marker = "|" + key + "=";
        int start = topic.indexOf(marker);
        if (start < 0) {
            return null;
        }
        start += marker.length();
        int end = topic.indexOf('|', start);
        return end < 0 ? topic.substring(start) : topic.substring(start, end);
    }

    private static String slug(String value) {
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
        if (normalized.isBlank()) {
            normalized = "member";
        }
        return normalized.length() > 72 ? normalized.substring(0, 72).replaceAll("-$", "") : normalized;
    }

    private static String sanitizeTopic(String value) {
        return value.replace("|", " ").replace("\n", " ").replace("\r", " ");
    }

    public static final class TicketType {
        private final String id;
        private final String label;
        private final String emoji;
        private final String channelPrefix;

        private TicketType(String id, String label, String emoji, String channelPrefix) {
            this.id = id;
            this.label = label;
            this.emoji = emoji;
            this.channelPrefix = channelPrefix;
        }

        private static TicketType fromId(String id) {
            return switch (id) {
                case "partner" -> new TicketType("partner", "Partner", "🤝", "partner");
                case "support" -> new TicketType("support", "Hỗ trợ", "🛟", "ho-tro");
                case "feedback" -> new TicketType("feedback", "Khác – Ý kiến", "💡", "y-kien");
                default -> null;
            };
        }
    }
}
