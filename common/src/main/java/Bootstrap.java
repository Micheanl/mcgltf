package github.micheanl.mcgltf;

public final class Bootstrap {
    public static final String NAMESPACE = "mcgltf";

    private Bootstrap() {}

    public static void initialize() {
        if (Bindings.VERSION != 13) {
            throw new UnsatisfiedLinkError("Incompatible MCglTF native library");
        }
    }
}
