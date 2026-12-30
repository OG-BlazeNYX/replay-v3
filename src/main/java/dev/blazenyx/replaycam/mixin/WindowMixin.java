package dev.blazenyx.replaycam.mixin;

import com.mojang.blaze3d.platform.Window;
import dev.blazenyx.replaycam.Exporter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Makes the game render at the export resolution, whatever the window size. */
@Mixin(Window.class)
public class WindowMixin {
    @Inject(method = "getWidth", at = @At("HEAD"), cancellable = true)
    private void replaycam$width(CallbackInfoReturnable<Integer> cir) {
        if (Exporter.width() > 0) cir.setReturnValue(Exporter.width());
    }

    @Inject(method = "getHeight", at = @At("HEAD"), cancellable = true)
    private void replaycam$height(CallbackInfoReturnable<Integer> cir) {
        if (Exporter.height() > 0) cir.setReturnValue(Exporter.height());
    }
}
