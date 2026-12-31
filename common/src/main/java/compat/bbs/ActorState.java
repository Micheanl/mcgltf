package github.micheanl.mcgltf.compat.bbs;

import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.Speech;
import github.micheanl.mcgltf.compat.VoiceChat;
import java.util.Locale;
import java.util.function.ToDoubleFunction;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.forms.entities.MCEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

record ActorState(IEntity actor, float partialTick, double time) {
    private Entity entity() { return actor instanceof MCEntity wrapper ? wrapper.getMcEntity() : null; }

    private double variable(int index) {
        var current = actor.getExtraVariables();
        if (current == null || index >= current.length) return 0;
        var previous = actor.getPrevExtraVariables();
        if (previous == null || index >= previous.length) return current[index];
        return previous[index] + (current[index] - previous[index]) * partialTick;
    }

    static ToDoubleFunction<ActorState> input(String name) {
        if (name.startsWith("variable.")) {
            int index = Integer.parseInt(name.substring("variable.".length()));
            if (index < 0) throw new IllegalArgumentException("Invalid actor variable " + name);
            return state -> state.variable(index);
        }
        if (name.startsWith("voice.")) {
            var channel = Speech.Channel.valueOf(name.substring("voice.".length()).toUpperCase(Locale.ROOT));
            return state -> {
                var player = state.entity();
                if (!Integrations.voiceChat() || player == null) return 0;
                return VoiceChat.level(player == Minecraft.getInstance().player ? null : player.getUUID(), channel);
            };
        }
        return switch (name) {
            case "time" -> ActorState::time;
            case "swing" -> state -> state.actor.getHandSwingProgress(state.partialTick);
            case "limb_position" -> state -> state.actor.getLimbPos(state.partialTick);
            case "limb_speed" -> state -> state.actor.getLimbSpeed(state.partialTick);
            case "head_yaw" -> state -> state.actor.getHeadYaw() - state.actor.getBodyYaw();
            case "head_pitch" -> state -> state.actor.getPitch();
            case "crouching" -> state -> state.actor.isSneaking() ? 1 : 0;
            case "sprinting" -> state -> state.actor.isSprinting() ? 1 : 0;
            case "grounded" -> state -> state.actor.isOnGround() ? 1 : 0;
            case "in_water" -> state -> state.actor.isTouchingWater() ? 1 : 0;
            case "riding" -> state -> state.entity() != null && state.entity().isPassenger() ? 1 : 0;
            case "seat" -> state -> state.entity() == null ? -1 : Scene.seat(state.entity());
            case "driver" -> state -> state.entity() != null && Scene.driver(state.entity()) ? 1 : 0;
            default -> {
                var signal = Scene.signal(name);
                yield signal == null ? null : state -> state.entity() == null ? 0
                        : signal.read(state.entity(), "model", state.partialTick);
            }
        };
    }
}
