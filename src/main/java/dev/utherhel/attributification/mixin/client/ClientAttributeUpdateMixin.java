package dev.utherhel.attributification.mixin.client;

import dev.kikugie.fletching_table.mixin.MixinEnvironment;
import dev.utherhel.attributification.util.AttributeMapAccess;
import net.minecraft.client.multiplayer.ClientPacketListener;
//? if >=1.20.5 {
import net.minecraft.core.Holder;
//?}
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The server sends every instance as it is: a target it created with the target's own values, a source's own
 * instance with the source's. The client applies each to the instance of the attribute it names, without the
 * source → target redirect (which would put a source's record on the target, converting its modifiers again):
 * the lookup runs suspended, like a load ({@code AttributeMapAccess#attributification$suspend}). A lookup of
 * the target still creates it on the client, so the record has an instance to go to. Client only.
 */
@MixinEnvironment(type = MixinEnvironment.Env.CLIENT)
@Mixin(ClientPacketListener.class)
public abstract class ClientAttributeUpdateMixin {

    @Redirect(
        method = "handleUpdateAttributes",
        //? if >=1.20.5 {
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/attributes/AttributeMap;getInstance(Lnet/minecraft/core/Holder;)Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;")
        //?} else {
        /*at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/attributes/AttributeMap;getInstance(Lnet/minecraft/world/entity/ai/attributes/Attribute;)Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;")
        *///?}
    )
    //? if >=1.20.5 {
    private AttributeInstance attributification$lookupAsSent(AttributeMap map, Holder<Attribute> attribute) {
    //?} else {
    /*private AttributeInstance attributification$lookupAsSent(AttributeMap map, Attribute attribute) {
    *///?}
        AttributeMapAccess access = (AttributeMapAccess) map;
        access.attributification$suspend(null);
        try {
            return map.getInstance(attribute);
        } finally {
            access.attributification$resume();
        }
    }
}
