package github.micheanl.mcgltf;

import java.util.regex.Pattern;

public final class PackLighting {
    public static final String INSTANCE_SAMPLER = "mcgltfInstanceTransforms";
    private static final Pattern MODEL_VIEW = Pattern.compile("\\bgl_ModelViewMatrix\\b");
    private static final Pattern FTRANSFORM = Pattern.compile("\\bftransform\\s*\\(\\s*\\)");
    private static final Pattern MAIN_DECL = Pattern.compile("void\\s+main\\s*\\(\\s*\\)\\s*\\{");
    private static final String HELPER = """
            uniform sampler2D mcgltfInstanceTransforms;
            mat4 mcgltfModelView;
            mat4 mcgltfReadModelView(mat4 original) {
                int id = gl_InstanceID;
                if (id == 0) return original;
                ivec2 sz = textureSize(mcgltfInstanceTransforms, 0);
                if (sz.x != 4 || id >= sz.y) return original;
                return mat4(
                    texelFetch(mcgltfInstanceTransforms, ivec2(0, id), 0),
                    texelFetch(mcgltfInstanceTransforms, ivec2(1, id), 0),
                    texelFetch(mcgltfInstanceTransforms, ivec2(2, id), 0),
                    texelFetch(mcgltfInstanceTransforms, ivec2(3, id), 0)
                );
            }
            """;

    private PackLighting() {}

    public static String extendVertex(String name, String source) {
        if (name == null || source == null) return source;
        boolean target = name.equals("gbuffers_entities")
                || name.equals("gbuffers_entities_glowing")
                || name.equals("gbuffers_entities_translucent")
                || name.equals("gbuffers_hand")
                || name.equals("shadow")
                || name.equals("shadow_entities");
        if (!target) return source;
        if (source.contains(INSTANCE_SAMPLER) || source.contains("mcgltfModelView")
                || source.contains("gl_InstanceID")) return source;
        boolean hasMv = MODEL_VIEW.matcher(source).find();
        boolean hasFt = FTRANSFORM.matcher(source).find();
        if (!hasMv && !hasFt) return source;
        var mainMatcher = MAIN_DECL.matcher(source);
        if (!mainMatcher.find()) return source;
        int mainStart = mainMatcher.start();
        int mainEnd = mainMatcher.end();
        if (mainMatcher.find()) return source;

        String head = source.substring(0, mainStart);
        String body = source.substring(mainEnd);
        String patchedBody = MODEL_VIEW.matcher(body).replaceAll("mcgltfModelView");
        patchedBody = FTRANSFORM.matcher(patchedBody).replaceAll("(gl_ProjectionMatrix * mcgltfModelView * gl_Vertex)");
        return head + HELPER + source.substring(mainStart, mainEnd)
                + "\n    mcgltfModelView = mcgltfReadModelView(gl_ModelViewMatrix);\n"
                + patchedBody;
    }
}
