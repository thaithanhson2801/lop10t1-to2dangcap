package vn.sodbot.server;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.Category;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.requests.RestAction;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class ServerLayoutResetService {
    private static final String CHAT_CATEGORY_NAME = "Khu Chat Chung";
    private static final String CLOSED_TICKET_CATEGORY_NAME = "Tickets-Closed";
    private static final String WORD_CHAIN_CHANNEL_NAME = "💬┃chat-chung";
    private static final EnumSet<Permission> READ_ONLY_ALLOWED = EnumSet.of(
            Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY);
    private static final EnumSet<Permission> READ_ONLY_DENIED = EnumSet.of(
            Permission.MESSAGE_SEND,
            Permission.MESSAGE_SEND_IN_THREADS,
            Permission.CREATE_PUBLIC_THREADS,
            Permission.CREATE_PRIVATE_THREADS);
    private static final EnumSet<Permission> BOT_READ_ONLY_ALLOWED = EnumSet.of(
            Permission.VIEW_CHANNEL,
            Permission.MESSAGE_SEND,
            Permission.MESSAGE_HISTORY,
            Permission.MESSAGE_ATTACH_FILES,
            Permission.MESSAGE_EMBED_LINKS,
            Permission.MESSAGE_ADD_REACTION);
    private static final List<ReadOnlyChannelSpec> READ_ONLY_CHANNELS = List.of(
            new ReadOnlyChannelSpec("welcome", Set.of("welcome")),
            new ReadOnlyChannelSpec("hướng-dẫn", Set.of("hướng-dẫn", "huong-dan")),
            new ReadOnlyChannelSpec("rules", Set.of("rules")),
            new ReadOnlyChannelSpec("thông-báo", Set.of("thông-báo", "thong-bao")),
            new ReadOnlyChannelSpec("booster", Set.of("booster", "boosters", "boost-server")),
            new ReadOnlyChannelSpec("giveaway", Set.of("giveaway")),
            new ReadOnlyChannelSpec("hỗ-trợ", Set.of("hỗ-trợ", "ho-tro", "support")));
    private static final List<CategorySpec> LAYOUT = List.of(
            new CategorySpec("Main", List.of(
                    new ChannelSpec("👋┃welcome", ChannelType.TEXT),
                    new ChannelSpec("📖┃hướng-dẫn", ChannelType.TEXT),
                    new ChannelSpec("📜┃rules", ChannelType.TEXT),
                    new ChannelSpec("📢┃thông-báo", ChannelType.TEXT),
                    new ChannelSpec("💎┃boost-server", ChannelType.TEXT),
                    new ChannelSpec("🎉┃giveaway", ChannelType.TEXT))),
            new CategorySpec("Khu Chat Chung", List.of(
                    new ChannelSpec("💬┃chat-chung", ChannelType.TEXT),
                    new ChannelSpec("🎮┃chat-game", ChannelType.TEXT),
                    new ChannelSpec("🤖┃lệnh-bot", ChannelType.TEXT),
                    new ChannelSpec("🎫┃hỗ-trợ", ChannelType.TEXT))),
            new CategorySpec("Khu Voice", List.of(
                    new ChannelSpec("☕┃sảnh-chờ", ChannelType.VOICE),
                    new ChannelSpec("🎧┃voice-1", ChannelType.VOICE),
                    new ChannelSpec("🎧┃voice-2", ChannelType.VOICE),
                    new ChannelSpec("💤┃afk", ChannelType.VOICE))),
            new CategorySpec(CLOSED_TICKET_CATEGORY_NAME, List.of()));

    private final java.util.Set<String> activeGuilds = ConcurrentHashMap.newKeySet();

    public CompletableFuture<ReadOnlyResult> configureReadOnlyChannels(Guild guild) {
        List<TextChannel> targets = guild.getTextChannels().stream()
                .filter(channel -> findReadOnlySpec(channel.getName()) != null)
                .toList();
        List<String> missing = READ_ONLY_CHANNELS.stream()
                .filter(spec -> targets.stream().noneMatch(channel -> matches(channel.getName(), spec)))
                .map(ReadOnlyChannelSpec::label)
                .toList();
        List<String> failures = new ArrayList<>();
        AtomicInteger configuredChannels = new AtomicInteger();

        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (TextChannel channel : targets) {
            chain = chain.thenCompose(ignored -> applyReadOnlyPermissions(
                    guild, channel, failures, configuredChannels));
        }
        return chain.thenApply(ignored -> new ReadOnlyResult(
                configuredChannels.get(), missing, List.copyOf(failures)));
    }

    public CompletableFuture<RebuildResult> rebuild(Guild guild) {
        if (!activeGuilds.add(guild.getId())) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Một lần dựng lại server đang được xử lý."));
        }

        List<String> failures = new ArrayList<>();
        AtomicInteger deletedChannels = new AtomicInteger();
        AtomicInteger deletedCategories = new AtomicInteger();
        AtomicInteger deletedRoles = new AtomicInteger();
        AtomicInteger createdCategories = new AtomicInteger();
        AtomicInteger createdChannels = new AtomicInteger();
        AtomicReference<String> ticketCategoryId = new AtomicReference<>();
        AtomicReference<String> ticketClosedCategoryId = new AtomicReference<>();
        AtomicReference<String> wordChainChannelId = new AtomicReference<>();

        List<GuildChannel> channels = guild.getChannels().stream()
                .filter(channel -> !(channel instanceof Category))
                .toList();
        List<Category> categories = List.copyOf(guild.getCategories());
        List<Role> ordinaryRoles = guild.getRoles().stream()
                .filter(role -> !role.isPublicRole())
                .filter(role -> !role.isManaged())
                .filter(role -> !guild.getSelfMember().getRoles().contains(role))
                .toList();
        List<Role> roles = ordinaryRoles.stream()
                .filter(guild.getSelfMember()::canInteract)
                .toList();
        int skippedRoles = ordinaryRoles.size() - roles.size();

        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (GuildChannel channel : channels) {
            chain = chain.thenCompose(ignored -> run(
                    channel.delete(),
                    "Không xóa được kênh " + channel.getName(),
                    failures,
                    deletedChannels::incrementAndGet));
        }
        for (Category category : categories) {
            chain = chain.thenCompose(ignored -> run(
                    category.delete(),
                    "Không xóa được danh mục " + category.getName(),
                    failures,
                    deletedCategories::incrementAndGet));
        }
        for (Role role : roles) {
            chain = chain.thenCompose(ignored -> run(
                    role.delete(),
                    "Không xóa được role " + role.getName(),
                    failures,
                    deletedRoles::incrementAndGet));
        }

        for (CategorySpec categorySpec : LAYOUT) {
            chain = chain.thenCompose(ignored -> createCategory(
                            guild, categorySpec, failures, ticketCategoryId, ticketClosedCategoryId))
                    .thenCompose(category -> {
                        if (category == null) {
                            return CompletableFuture.completedFuture(null);
                        }
                        createdCategories.incrementAndGet();
                        CompletableFuture<Void> categoryChain = CompletableFuture.completedFuture(null);
                        for (ChannelSpec channelSpec : categorySpec.channels()) {
                            categoryChain = categoryChain.thenCompose(ignored -> createChannel(
                                    guild, category, channelSpec, failures, createdChannels, wordChainChannelId));
                        }
                        return categoryChain;
                    });
        }

        return chain.thenApply(ignored -> new RebuildResult(
                        deletedChannels.get(),
                        deletedCategories.get(),
                        deletedRoles.get(),
                        skippedRoles,
                        createdCategories.get(),
                        createdChannels.get(),
                        ticketCategoryId.get(),
                        ticketClosedCategoryId.get(),
                        wordChainChannelId.get(),
                        List.copyOf(failures)))
                .whenComplete((ignored, error) -> activeGuilds.remove(guild.getId()));
    }

    private CompletableFuture<Category> createCategory(
            Guild guild,
            CategorySpec categorySpec,
            List<String> failures,
            AtomicReference<String> ticketCategoryId,
            AtomicReference<String> ticketClosedCategoryId) {
        try {
            return guild.createCategory(categorySpec.name()).submit()
                    .handle((category, error) -> {
                        if (error != null) {
                            failures.add("Không tạo được danh mục " + categorySpec.name()
                                    + ": " + errorMessage(error));
                            return null;
                        }
                        if (categorySpec.name().equals(CHAT_CATEGORY_NAME)) {
                            ticketCategoryId.set(category.getId());
                        } else if (categorySpec.name().equals(CLOSED_TICKET_CATEGORY_NAME)) {
                            ticketClosedCategoryId.set(category.getId());
                        }
                        return category;
                    });
        } catch (RuntimeException error) {
            failures.add("Không tạo được danh mục " + categorySpec.name()
                    + ": " + errorMessage(error));
            return CompletableFuture.completedFuture(null);
        }
    }

    private CompletableFuture<Void> createChannel(
            Guild guild,
            Category category,
            ChannelSpec channelSpec,
            List<String> failures,
            AtomicInteger createdChannels,
            AtomicReference<String> wordChainChannelId) {
        RestAction<?> action;
        try {
            if (channelSpec.type() == ChannelType.TEXT) {
                var textAction = guild.createTextChannel(channelSpec.name(), category);
                if (findReadOnlySpec(channelSpec.name()) != null) {
                    textAction.addPermissionOverride(
                                    guild.getPublicRole(), READ_ONLY_ALLOWED, READ_ONLY_DENIED)
                            .addPermissionOverride(guild.getSelfMember(), BOT_READ_ONLY_ALLOWED, null);
                }
                action = textAction;
            } else {
                action = guild.createVoiceChannel(channelSpec.name(), category);
            }
        } catch (RuntimeException error) {
            failures.add("Không tạo được kênh " + channelSpec.name() + ": " + errorMessage(error));
            return CompletableFuture.completedFuture(null);
        }
        try {
            return action.submit().handle((created, error) -> {
                if (error != null) {
                    failures.add("Không tạo được kênh " + channelSpec.name() + ": " + errorMessage(error));
                } else {
                    createdChannels.incrementAndGet();
                    if (channelSpec.name().equals(WORD_CHAIN_CHANNEL_NAME)
                            && created instanceof GuildChannel createdChannel) {
                        wordChainChannelId.set(createdChannel.getId());
                    }
                }
                return (Void) null;
            });
        } catch (RuntimeException error) {
            failures.add("Không tạo được kênh " + channelSpec.name() + ": " + errorMessage(error));
            return CompletableFuture.completedFuture(null);
        }
    }

    private CompletableFuture<Void> applyReadOnlyPermissions(
            Guild guild,
            TextChannel channel,
            List<String> failures,
            AtomicInteger configuredChannels) {
        try {
            CompletableFuture<Void> everyoneUpdate = run(
                    channel.upsertPermissionOverride(guild.getPublicRole())
                            .grant(READ_ONLY_ALLOWED)
                            .deny(READ_ONLY_DENIED),
                    "Không đặt được quyền chỉ xem cho #" + channel.getName(),
                    failures,
                    configuredChannels::incrementAndGet);
            return everyoneUpdate.thenCompose(ignored -> {
                try {
                    return run(
                            channel.upsertPermissionOverride(guild.getSelfMember())
                                    .grant(BOT_READ_ONLY_ALLOWED),
                            "Không cấp được quyền gửi tin cho bot tại #" + channel.getName(),
                            failures,
                            () -> { });
                } catch (RuntimeException error) {
                    failures.add("Không cấp được quyền gửi tin cho bot tại #" + channel.getName()
                            + ": " + errorMessage(error));
                    return CompletableFuture.completedFuture(null);
                }
            });
        } catch (RuntimeException error) {
            failures.add("Không đặt được quyền chỉ xem cho #" + channel.getName()
                    + ": " + errorMessage(error));
            return CompletableFuture.completedFuture(null);
        }
    }

    private static ReadOnlyChannelSpec findReadOnlySpec(String channelName) {
        return READ_ONLY_CHANNELS.stream()
                .filter(spec -> matches(channelName, spec))
                .findFirst()
                .orElse(null);
    }

    private static boolean matches(String channelName, ReadOnlyChannelSpec spec) {
        int separator = channelName.lastIndexOf('┃');
        String suffix = (separator < 0 ? channelName : channelName.substring(separator + 1))
                .trim()
                .replace(' ', '-')
                .toLowerCase(Locale.ROOT);
        return spec.aliases().contains(suffix);
    }

    private CompletableFuture<Void> run(
            RestAction<?> action, String description, List<String> failures, Runnable onSuccess) {
        try {
            return action.submit().handle((ignored, error) -> {
                if (error != null) {
                    failures.add(description + ": " + errorMessage(error));
                } else {
                    onSuccess.run();
                }
                return (Void) null;
            });
        } catch (RuntimeException error) {
            failures.add(description + ": " + errorMessage(error));
            return CompletableFuture.completedFuture(null);
        }
    }

    private static String errorMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    private enum ChannelType {
        TEXT,
        VOICE
    }

    private record ChannelSpec(String name, ChannelType type) {
    }

    private record CategorySpec(String name, List<ChannelSpec> channels) {
    }

    private record ReadOnlyChannelSpec(String label, Set<String> aliases) {
    }

    public record ReadOnlyResult(
            int configuredChannels,
            List<String> missingChannels,
            List<String> failures) {
    }

    public record RebuildResult(
            int deletedChannels,
            int deletedCategories,
            int deletedRoles,
            int skippedRoles,
            int createdCategories,
            int createdChannels,
            String ticketCategoryId,
            String ticketClosedCategoryId,
            String wordChainChannelId,
            List<String> failures) {
    }
}
