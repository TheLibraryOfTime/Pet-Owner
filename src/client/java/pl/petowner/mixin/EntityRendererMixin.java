package pl.petowner.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.petowner.OwnerLabelState;
import pl.petowner.PetOwnerClient;

@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void petowner$extractLabel(Entity entity, EntityRenderState state, float tickProgress, CallbackInfo callback) {
        PetOwnerClient mod = PetOwnerClient.instance();
        Component label = mod == null ? null : mod.label(entity);
        Vec3 anchor = null;
        if (label != null) {
            anchor = entity.getAttachments().getNullable(EntityAttachment.NAME_TAG, 0, entity.getYRot(tickProgress));
            if (anchor == null) {
                anchor = new Vec3(0, state.boundingBoxHeight, 0);
            }
        }
        ((OwnerLabelState) state).petowner$setLabel(label, anchor);
    }

    @Inject(method = "submitNameTag", at = @At("TAIL"))
    private void petowner$submitLabel(EntityRenderState state, PoseStack poses, SubmitNodeCollector collector,
                                      CameraRenderState camera, CallbackInfo callback) {
        OwnerLabelState ownerState = (OwnerLabelState) state;
        Component label = ownerState.petowner$label();
        if (label == null) {
            return;
        }
        float scale = PetOwnerClient.instance().labelScale();
        Vec3 anchor = ownerState.petowner$anchor();
        double extraHeight = state.nameTag == null ? 0 : 0.26 * Math.max(1, scale);
        poses.pushPose();
        poses.translate(anchor.x, anchor.y + 0.5 + extraHeight, anchor.z);
        poses.scale(scale, scale, scale);
        collector.submitNameTag(poses, new Vec3(0, -0.5, 0), 0, label, !state.isDiscrete,
                state.lightCoords, state.distanceToCameraSq, camera);
        poses.popPose();
    }
}
