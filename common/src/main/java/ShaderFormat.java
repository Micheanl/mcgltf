package github.micheanl.mcgltf;

import java.util.Locale;

public enum ShaderFormat {
    LAB_PBR,
    OLD_PBR;

    public static ShaderFormat parse(String name) {
        return switch (name.toLowerCase(Locale.ROOT).replace('_', '-')) {
            case "lab-pbr", "labpbr" -> LAB_PBR;
            case "old-pbr", "oldpbr" -> OLD_PBR;
            default -> throw new IllegalArgumentException("Unknown shader format " + name);
        };
    }
}
