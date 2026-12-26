package pl.petowner.mixin;

import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import pl.petowner.OwnerLabelState;

@Mixin(EntityRenderState.class)
abstract class EntityRenderStateMixin implements OwnerLabelState {
    @Unique private Component petowner$ownerLabel;
    @Unique private Vec3 petowner$ownerAnchor;

    @Override
    public void petowner$setLabel(Component label, Vec3 anchor) {
        petowner$ownerLabel = label;
        petowner$ownerAnchor = anchor;
    }

    @Override
    public Component petowner$label() {
        return petowner$ownerLabel;
    }

    @Override
    public Vec3 petowner$anchor() {
        return petowner$ownerAnchor;
    }
}
