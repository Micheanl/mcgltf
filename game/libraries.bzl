"Game classpaths"

load("@rules_java//java:java_import.bzl", "java_import")
load("@rules_java//java:java_single_jar.bzl", "java_single_jar")
load("//game:remap.bzl", "remap")

def _jars(name, repo):
    client = repo + "client.jar"
    api = repo + "fabric_api"
    if name.startswith("1.21."):
        client = remap(name, name + "/client", client, "official", "named")
        java_single_jar(
            name = name + "/modules",
            deps = [api],
            multi_release = False,
        )
        api = remap(name, name + "/api", ":" + name + "/modules", "intermediary", "named")
    return {
        name: [client, repo + "compile_libraries", repo + "mixin", "@joml//file"],
        name + "/fabric": [api, repo + "fabric_libraries", "@fabric_loader//file"],
        name + "/neoforge": [repo + "neoforge.jar", repo + "fml.jar", repo + "neoforge_libraries"],
    }

def minecraft(name):
    for library, jars in _jars(name, "@mc_" + name + "//:").items():
        java_import(
            name = library,
            jars = jars,
            neverlink = True,
        )
