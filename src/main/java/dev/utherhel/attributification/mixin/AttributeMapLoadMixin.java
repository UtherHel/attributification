package dev.utherhel.attributification.mixin;

//? if fabric || (neoforge && >=1.21) {
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.utherhel.attributification.util.AttributeMapAccess;
//? if >=1.21.6 {
/*import java.util.List;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
*///?} else {
import net.minecraft.nbt.ListTag;
//?}
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Suspends the redirects of {@link AttributeContainerMixin} while the map loads saved attributes or copies
 * another map's. The suspension ends in a finally block, so an exception inside cannot leave the map
 * suspended, with its redirected sources resolving to no instance.
 */
@Mixin(AttributeMap.class)
public abstract class AttributeMapLoadMixin {

    //? if >=1.21.6 {
    /*@WrapMethod(method = "apply")
    private void suspendWhileLoading(List<AttributeInstance.Packed> saved, Operation<Void> original) {
    *///?} else {
    @WrapMethod(method = "load")
    private void suspendWhileLoading(ListTag saved, Operation<Void> original) {
    //?}
        AttributeMapAccess self = (AttributeMapAccess) this;
        self.attributification$suspend(null);
        self.attributification$beforeLoad();
        try {
            original.call(saved);
        } finally {
            self.attributification$resume();
        }
        self.attributification$afterLoad();
    }

    //? if >=1.21.2 {
    /*@WrapMethod(method = {"assignAllValues", "assignBaseValues", "assignPermanentModifiers"})
    *///?} else if >=1.21 {
    @WrapMethod(method = {"assignAllValues", "assignBaseValues"})
    //?} else {
    /*@WrapMethod(method = "assignValues")
    *///?}
    private void suspendWhileCopying(AttributeMap other, Operation<Void> original) {
        AttributeMapAccess self = (AttributeMapAccess) this;
        self.attributification$suspend(null);
        try {
            original.call(other);
        } finally {
            self.attributification$resume();
        }
    }
}
//?} else {
/*import dev.utherhel.attributification.util.AttributeMapAccess;
import dev.utherhel.attributification.util.AttributeRedirects;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/^*
 * Suspends the redirects of {@link AttributeContainerMixin} while the map loads saved attributes or copies
 * another map's. Without MixinExtras the suspension ends in a RETURN hook, which an exception skips: the
 * map remembers the suspending method, and a later lookup that no longer finds it on the stack ends the
 * suspension (see AttributeContainerMixin#attributification$isSuspended).
 ^/
@Mixin(AttributeMap.class)
public abstract class AttributeMapLoadMixin {

    @Inject(method = {"load", "assignValues"}, at = @At("HEAD"))
    private void suspendRedirects(CallbackInfo ci) {
        ((AttributeMapAccess) this).attributification$suspend(AttributeRedirects.innermostMethodOf(AttributeMap.class));
    }

    @Inject(method = "load", at = @At("HEAD"))
    private void beforeLoad(CallbackInfo ci) {
        ((AttributeMapAccess) this).attributification$beforeLoad();
    }

    @Inject(method = {"load", "assignValues"}, at = @At("RETURN"))
    private void resumeRedirects(CallbackInfo ci) {
        ((AttributeMapAccess) this).attributification$resume();
    }

    @Inject(method = "load", at = @At("RETURN"))
    private void afterLoad(CallbackInfo ci) {
        ((AttributeMapAccess) this).attributification$afterLoad();
    }
}
*///?}
