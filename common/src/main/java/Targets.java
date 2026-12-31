package github.micheanl.mcgltf;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class Targets {
    private enum Action { FOLLOW, REACH, AIM }
    private enum Relation { SELF, VEHICLE, PASSENGER }

    private record Link(int node, int anchor, int priority, Relation relation, int passenger, String source, String view,
                        String socket, Action action, Vector3f offset, Vector3f direction, float weight, boolean required) {}

    private final List<Link> links = new ArrayList<>();

    Targets(Model model, JsonObject profile) {
        if (!profile.has("targets")) return;
        for (var value : profile.getAsJsonArray("targets")) {
            var link = value.getAsJsonObject();
            int node = Sockets.node(model, Motion.required(link, "node"));
            int anchor = link.has("anchor") ? Sockets.node(model, link.get("anchor")) : -1;
            var action = Action.valueOf(Motion.required(link, "action").getAsString().toUpperCase(Locale.ROOT));
            if (action == Action.REACH) model.rig().requireChain(node);
            var relation = link.has("relation") ? Relation.valueOf(link.get("relation").getAsString().toUpperCase(Locale.ROOT)) : Relation.SELF;
            int passenger = link.has("passenger") ? link.get("passenger").getAsInt() : 0;
            int priority = link.has("priority") ? link.get("priority").getAsInt() : 0;
            var offset = link.has("offset") ? Motion.vector(link.get("offset")) : new Vector3f();
            var direction = switch (action) {
                case FOLLOW -> new Vector3f();
                case REACH -> Motion.vector(Motion.required(link, "pole"));
                case AIM -> Motion.vector(Motion.required(link, "axis"));
            };
            float weight = Motion.number(link, "weight", 1);
            if (weight < 0 || weight > 1 || action == Action.FOLLOW && (weight != 1 || anchor >= 0)
                    || action == Action.AIM && direction.lengthSquared() == 0 || passenger < 0) {
                throw new IllegalArgumentException("Invalid socket constraint on node " + node);
            }
            links.add(new Link(node, anchor, priority, relation, passenger, Motion.required(link, "source").getAsString(),
                    Motion.required(link, "view").getAsString(), Motion.required(link, "socket").getAsString(),
                    action, offset, direction, weight, link.has("required") && link.get("required").getAsBoolean()));
        }
        links.sort(Comparator.comparingInt(Link::priority));
    }

    boolean apply(Scene.Subject subject, float partialTick, Pose pose) {
        if (links.isEmpty()) return true;
        if (!(subject.owner() instanceof Entity owner)) {
            return links.stream().noneMatch(Link::required);
        }
        var inverse = subject.space() == null ? null : subject.space().matrix(new Matrix4d()).invertAffine();
        var target = new Matrix4d();
        for (var link : links) {
            var entity = switch (link.relation) {
                case SELF -> owner;
                case VEHICLE -> owner.getVehicle();
                case PASSENGER -> link.passenger < owner.getPassengers().size() ? owner.getPassengers().get(link.passenger) : null;
            };
            var socket = link.socket;
            if (entity != null && link.relation == Relation.VEHICLE && socket.contains("{seat}")) {
                int seat = Scene.seat(owner);
                if (seat < 0) entity = null;
                else socket = socket.replace("{seat}", Integer.toString(seat));
            }
            if (link.anchor >= 0) {
                var local = new Matrix4f();
                if (!Scene.resolve(link.source, entity, link.view, socket, partialTick, null, local)) {
                    if (link.required) return false;
                    continue;
                }
                var offset = local.transformPosition(link.offset, new Vector3f());
                if (link.action == Action.REACH) pose.reach(link.node, link.anchor, offset, link.direction, link.weight);
                else pose.aim(link.node, link.direction, link.anchor, offset, link.weight);
                continue;
            }
            if (inverse == null || !inverse.isFinite() || !Scene.locate(link.source, entity, link.view, socket, partialTick, target)) {
                if (link.required) return false;
                continue;
            }
            inverse.mul(target, target).translate(link.offset.x, link.offset.y, link.offset.z);
            var local = new Matrix4f().set(target);
            if (!local.isFinite()) return false;
            switch (link.action) {
                case FOLLOW -> pose.follow(link.node, local);
                case REACH -> pose.reach(link.node, local.getTranslation(new Vector3f()), link.direction, link.weight);
                case AIM -> pose.aim(link.node, link.direction, local.getTranslation(new Vector3f()), link.weight);
            }
        }
        return true;
    }
}
