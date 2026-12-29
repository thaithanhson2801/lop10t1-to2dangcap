package vn.sodbot.listeners;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.guild.GuildReadyEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sodbot.commands.CommandRegistrar;
import vn.sodbot.tickets.TicketService;

public final class GuildLifecycleListener extends ListenerAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(GuildLifecycleListener.class);
    private final TicketService tickets;

    public GuildLifecycleListener(TicketService tickets) {
        this.tickets = tickets;
    }

    @Override
    public void onGuildReady(GuildReadyEvent event) {
        syncGuild(event.getGuild());
    }

    private void syncGuild(Guild guild) {
        tickets.ensureGuildCategories(guild, () -> tickets.movePreviouslyClosedTickets(guild));
        guild.updateCommands().addCommands(CommandRegistrar.commands()).queue(
                ignored -> LOGGER.info("Đã đồng bộ slash commands cho server {}.", guild.getName()),
                error -> LOGGER.error("Không thể đồng bộ slash commands cho server {}.", guild.getName(), error));
    }
}
