package dev.utherhel.attributification.neoforge.gui;

//? if neoforge && >=1.20.5 {
/*import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.gui.network.AdminGate;
import dev.utherhel.attributification.gui.network.OpenGuiPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import static net.minecraft.commands.Commands.literal;

/^*
 * Registers the {@code /attributification gui} command on the NeoForge server.
 * <p>
 * Sends an {@link OpenGuiPayload} to the executing player, which the client
 * handles by opening the mappings editor screen. Fails for the console and for
 * a client that does not have the mod.
 ^/
@EventBusSubscriber(modid = Attributifaction.MOD_ID)
public final class AttributificationCommand {

    private AttributificationCommand() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                literal("attributification")
                        .requires(AdminGate::isOperator)
                        .then(literal("gui")
                                .executes(ctx -> {
                                    CommandSourceStack source = ctx.getSource();
                                    if (!(source.getEntity() instanceof ServerPlayer player)) {
                                        source.sendFailure(Component.translatable("command.attributification.gui.player_only"));
                                        return 0;
                                    }
                                    if (!player.connection.hasChannel(OpenGuiPayload.ID)) {
                                        source.sendFailure(Component.translatable("command.attributification.gui.client_missing"));
                                        return 0;
                                    }
                                    PacketDistributor.sendToPlayer(player, new OpenGuiPayload());
                                    source.sendSuccess(
                                            () -> Component.translatable("command.attributification.gui.opening"),
                                            false
                                    );
                                    return 1;
                                })
                        )
        );
    }
}
*///?}
