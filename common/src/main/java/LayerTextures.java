package github.micheanl.mcgltf;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

record LayerTextures(String color, String geometry, String pose, String lighting, List<String> maps,
                     boolean cull, boolean oit, MaterialProgram program) {
    static final int FIRST = 3;
    private static final List<String> INPUTS = IntStream.rangeClosed(FIRST, 11).mapToObj(i -> "Sampler" + i).toList();
    private static final List<String> BASIC = INPUTS.subList(0, 6);

    static List<String> samplers(MaterialProgram program) {
        return program.physical() ? INPUTS : BASIC;
    }

    static String location(String path) {
        return path.indexOf(':') >= 0 ? path : Bootstrap.NAMESPACE + ":" + path;
    }

    static List<String> extend(List<String> parent, MaterialProgram program) {
        var names = new ArrayList<>(parent);
        names.addAll(samplers(program));
        return names;
    }

    List<String> inputs() {
        var names = new ArrayList<String>(3 + maps.size());
        names.add(geometry);
        names.add(pose);
        names.add(lighting);
        names.addAll(maps);
        return names;
    }
}
