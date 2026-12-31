package github.micheanl.mcgltf;

public interface Instancing {
    void setInstanceCount(int count);

    static boolean configure(Object layer, int copies) {
        if (layer instanceof Instancing instancing) {
            instancing.setInstanceCount(copies);
            return true;
        }
        return false;
    }
}
