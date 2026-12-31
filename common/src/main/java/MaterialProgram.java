package github.micheanl.mcgltf;

public enum MaterialProgram {
    DEFORM("deform"),
    LAYERED("layered"),
    TRANSMISSION("transmission");

    private final String path;

    MaterialProgram(String path) { this.path = path; }

    public String path() { return path; }
    String vertex() { return physical() ? "core/physical" : shader(); }
    String shader() { return "core/" + path; }
    boolean physical() { return this != DEFORM; }
}
