package vn.sodbot;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.utils.cache.CacheFlag;
import net.dv8tion.jda.api.requests.GatewayIntent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.commands.SlashCommandListener;
import vn.sodbot.config.BotConfig;
import vn.sodbot.config.EnvLoader;
import vn.sodbot.economy.GamblingService;
import vn.sodbot.game.WordChainGameService;
import vn.sodbot.game.WordDictionary;
import vn.sodbot.listeners.GamblingInteractionListener;
import vn.sodbot.listeners.GuildLifecycleListener;
import vn.sodbot.listeners.WordChainListener;
import vn.sodbot.listeners.TicketInteractionListener;
import vn.sodbot.server.ServerLayoutResetService;
import vn.sodbot.storage.GameStore;
import vn.sodbot.tickets.TicketService;

import javax.security.auth.login.LoginException;
import java.io.IOException;
import java.nio.file.Path;

public final class Main {
    private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);

    private Main() {
    }

    public static void main(String[] args) {
        try {
            start();
        } catch (IOException | LoginException | IllegalStateException exception) {
            LOGGER.error("Không thể khởi động bot.", exception);
            System.exit(1);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOGGER.error("Quá trình khởi động bot bị gián đoạn.", exception);
            System.exit(1);
        }
    }

    private static void start() throws IOException, LoginException, InterruptedException {
        BotConfig config = BotConfig.load(Path.of("config.json"));
        WordDictionary dictionary = WordDictionary.load(Path.of("words.json"));
        WordChainGameService game = new WordChainGameService(
                new GameStore(Path.of("data", "game-state.json")),
                dictionary,
                config.isResetOnFail());
        GamblingService gambling = new GamblingService(Path.of("data", "gambling-state.json"));
        TicketService tickets = new TicketService(config);
        String token = EnvLoader.require("DISCORD_TOKEN");

        JDA jda = JDABuilder.createDefault(
                token,
                GatewayIntent.GUILD_MESSAGES,
                GatewayIntent.MESSAGE_CONTENT)
                .disableCache(CacheFlag.VOICE_STATE, CacheFlag.EMOJI, CacheFlag.STICKER, CacheFlag.SCHEDULED_EVENTS)
                .addEventListeners(
                        new SlashCommandListener(
                                config, game, tickets, new ServerLayoutResetService(), gambling),
                        new GamblingInteractionListener(gambling),
                        new WordChainListener(game),
                        new TicketInteractionListener(tickets),
                        new GuildLifecycleListener(tickets))
                .build();
        jda.awaitReady();
        jda.getPresence().setActivity(Activity.playing("SonwDZ on Top!"));
        jda.updateCommands().queue(
                ignored -> LOGGER.info("Đã xóa các slash commands toàn cục trùng với lệnh theo server."),
                error -> LOGGER.error("Không thể đăng ký slash commands.", error));
        LOGGER.info("Bot đã đăng nhập và sẵn sàng.");
    }
}
