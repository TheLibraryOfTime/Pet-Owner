package pl.petowner.mixin;

import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.petowner.PetOwnerClient;

import java.util.concurrent.CompletableFuture;

@Mixin(CommandSuggestions.class)
abstract class CommandSuggestionsMixin {
    @Shadow @Final private EditBox input;
    @Shadow @Final private Screen screen;
    @Shadow @Final private Minecraft minecraft;
    @Shadow private boolean keepSuggestions;
    @Shadow private boolean allowSuggestions;
    @Shadow private CompletableFuture<Suggestions> pendingSuggestions;

    @Shadow public abstract void showSuggestions(boolean narrator);

    @Inject(method = "updateCommandInfo", at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V",
            shift = At.Shift.AFTER), cancellable = true)
    private void petowner$suggestLocalCommands(CallbackInfo callback) {
        PetOwnerClient mod = PetOwnerClient.instance();
        if (mod == null || !(screen instanceof ChatScreen) || !input.getValue().startsWith("&")) {
            return;
        }
        if (!keepSuggestions) {
            pendingSuggestions = mod.completions(input.getValue(), input.getCursorPosition());
            if (allowSuggestions && minecraft.options.autoSuggestions().get()) {
                showSuggestions(false);
            }
        }
        callback.cancel();
    }

    @Inject(method = "updateUsageInfo", at = @At("HEAD"), cancellable = true)
    private void petowner$ignoreOldServerSuggestions(CallbackInfo callback) {
        if (screen instanceof ChatScreen && input.getValue().startsWith("&")) {
            callback.cancel();
        }
    }
}
