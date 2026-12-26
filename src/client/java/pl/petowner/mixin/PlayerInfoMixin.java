package pl.petowner.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.petowner.PetOwnerClient;

@Mixin(ClientPacketListener.class)
abstract class PlayerInfoMixin {
    @Inject(method = "handlePlayerInfoUpdate", at = @At("TAIL"))
    private void petowner$rememberJoiningPlayers(ClientboundPlayerInfoUpdatePacket packet, CallbackInfo callback) {
        if (packet.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) {
            petowner$rememberTab();
        }
    }

    @Inject(method = "handlePlayerInfoRemove", at = @At("TAIL"))
    private void petowner$rememberLeavingPlayers(ClientboundPlayerInfoRemovePacket packet, CallbackInfo callback) {
        petowner$rememberTab();
    }

    @Unique
    private void petowner$rememberTab() {
        PetOwnerClient mod = PetOwnerClient.instance();
        if (mod != null) {
            mod.tabChanged((ClientPacketListener) (Object) this);
        }
    }
}
