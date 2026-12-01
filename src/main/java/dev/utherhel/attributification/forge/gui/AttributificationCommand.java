package dev.utherhel.attributification.forge.gui;

//? if forge || (neoforge && <1.20.5) {
/*import com.mojang.brigadier.CommandDispatcher;
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.gui.network.AdminGate;
import dev.utherhel.attributification.gui.network.OpenGuiPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
//? if forge {
/^import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
^///?} else {
import dev.utherhel.attributification.forge.network.PacketDistributor;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
//?}

import static net.minecraft.commands.Commands.literal;

@Mod.EventBusSubscriber(modid = Attributifaction.MOD_ID)
public final class AttributificationCommand {
    private AttributificationCommand() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();

        dispatcher.register(
            literal("attributification")
                .requires(AdminGate::isOperator)
                .then(literal("gui")
                    .executes(ctx -> {
                        CommandSourceStack source = ctx.getSource();
                        if (!(source.getEntity() instanceof ServerPlayer player)) {
                            source.sendFailure(Component.translatable("command.attributification.gui.player_only"));
                            return 0;
                        }
                        if (!clientHasMod(player)) {
                            source.sendFailure(Component.translatable("command.attributification.gui.client_missing"));
                            return 0;
                        }
                        AttributificationPayloadHandler.CHANNEL.send(
                            PacketDistributor.PLAYER.with(() -> player),
                            new OpenGuiPayload()
                        );
                        source.sendSuccess(() ->
                            Component.translatable("command.attributification.gui.opening"), false);
                        return 1;
                    }))
        );
    }

    // A client without the mod has no screen to open
    private static boolean clientHasMod(ServerPlayer player) {
        //? if forge {
        /^return AttributificationPayloadHandler.CHANNEL.isRemotePresent(player.connection.connection);
        ^///?} else {
        // The NeoForge 20.4 SimpleChannel shim (forge.network) cannot tell yet whether the client has the channel
        return true;
        //?}
    }
}
*///?}
