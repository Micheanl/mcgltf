package github.micheanl.mcgltf;

final class MeshShader implements AutoCloseable {
    static boolean available() {
        return false;
    }

    void beginBatch() {}

    void flushBatch() {}

    void endBatch() {}

    boolean submit(RenderContext context, ModelRenderer.Draw draw, Textures textures) {
        return false;
    }

    static void releaseShared() {}

    @Override
    public void close() {}
}
