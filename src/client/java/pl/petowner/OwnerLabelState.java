package pl.petowner;

import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

public interface OwnerLabelState {
    void petowner$setLabel(Component label, Vec3 anchor);

    Component petowner$label();

    Vec3 petowner$anchor();
}
