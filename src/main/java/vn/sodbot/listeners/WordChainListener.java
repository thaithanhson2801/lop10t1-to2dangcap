package vn.sodbot.listeners;

import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.game.WordChainGameService;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class WordChainListener extends ListenerAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(WordChainListener.class);
    private final WordChainGameService game;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "word-chain-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    public WordChainListener(WordChainGameService game) {
        this.game = game;
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.getAuthor().isBot() || !event.isFromGuild()) {
            return;
        }
        try {
            var result = game.submit(
                    event.getGuild().getId(),
                    event.getChannel().getId(),
                    event.getAuthor().getId(),
                    event.getMessage().getContentRaw());
            if (result.isEmpty()) {
                return;
            }
            switch (result.get().type()) {
                case VALID -> {
                    addReaction(event, "✅");
                    replyAndDelete(event, result.get().reason());
                }
                case INVALID, NOT_STARTED -> {
                    addReaction(event, "❌");
                    replyAndDelete(event, result.get().reason());
                }
                case FINISHED -> replyAndDelete(event, result.get().reason());
            }
        } catch (IOException exception) {
            LOGGER.error("Không lưu được lượt chơi nối từ.", exception);
            event.getMessage().reply("Bot không lưu được lượt chơi. Ván chưa được cập nhật; vui lòng thử lại.")
                    .queue(null, error -> LOGGER.warn("Không thể báo lỗi lưu lượt chơi cho người chơi.", error));
        }
    }

    private void addReaction(MessageReceivedEvent event, String unicode) {
        event.getMessage().addReaction(Emoji.fromUnicode(unicode))
                .queue(ignored -> { }, error -> LOGGER.warn("Không thể thêm reaction {}.", unicode, error));
    }

    private void replyAndDelete(MessageReceivedEvent event, String reason) {
        event.getMessage().reply(reason).queue(reply -> scheduler.schedule(
                () -> reply.delete().queue(
                        ignored -> { },
                        error -> LOGGER.debug("Không thể xóa thông báo lỗi nối từ sau 5 giây.", error)),
                5, TimeUnit.SECONDS), error -> LOGGER.warn("Không thể trả lời lượt nối từ sai.", error));
    }
}
