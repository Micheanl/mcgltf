"IntelliJ Platform SDK"

_BUILD = "263.9005.84"
_REPO = "https://www.jetbrains.com/intellij-repository/releases/com/jetbrains/intellij/"
_CENTRAL = "https://repo.maven.apache.org/maven2/org/jetbrains/"

_MODULES = {
    "core": "fffc986d0074cb25215f812383facf73bc50164002f447ed408381eb9a967d95",
    "core-ui": "2f46e8e7472045af191c12fa51abe1f62400d7577a45d2720249557b7fb310e3",
    "editor-ui": "8bcab7571dbcf7e893ae32f88958b105200043ea8c07fdd8ad86502a55febaa0",
    "execution-impl": "281e2077691014c032771b840ae276427886136b539f193bf4d82468f0a8e72c",
    "extensions": "e4d9dceede0216f244bc7c320166441afc9b5dc6e47dbe1b3ef7384019b29508",
    "ide": "99c145ae70edc04e37b4c7b878e121f1dbda4cf92dcbf8173d8fadfd69c2db5d",
    "ide-core": "2ba18651bc6fe41e44cf6570bafab7f243579e07b347f835be71b5dd4bde2cc8",
    "ide-impl": "1c3c8bf16f0a9de619fb9a2bc2e1f9f73f9ce53d37bc9950fba7bde268c774d1",
    "ide-util-io": "eb41555c7c66cbd2a99a8957c95f00a260b2aa5b97e9116b5768d3ae324d6f67",
    "util": "be97ac619c876f9d9c834a7351578f4639bd07f74ad2d451a587d99c6458164c",
    "util-base": "7f0efade48495a6b54f35d05686efdc6d4f7d27017a718130797e32cda8a6135",
    "util-rt": "75f4adf2be3365cfc174c0b70f316be90f6d0b939de10249c1837078ce36dc30",
}

_LANGUAGES = {
    "java/java-indexing": "b104b8fb26502f48b84d07356cace570a83324f51148332a42fa69e6898f8f34",
    "java/java-psi": "775ab3a999b7a3e96fc7486a6a444b207cec1893dd2feaf20b886ea70509f6d2",
    "toml/toml-core": "61ee21a7a3c57c61a844855566ad05ad734d41e96d9b3391525613560731b23e",
}

def _sdk(ctx):
    modules = {"platform/" + name: digest for name, digest in _MODULES.items()} | _LANGUAGES
    jars = [
        ctx.download(
            _REPO + "{0}/{1}/{2}-{1}.jar".format(path, _BUILD, module),
            module + ".jar",
            sha256 = digest,
            block = False,
        )
        for path, digest in modules.items()
        for module in [path.split("/")[-1]]
    ]
    ctx.download(
        _CENTRAL + "kotlin/kotlin-stdlib/2.4.21-RC/kotlin-stdlib-2.4.21-RC.jar",
        "kotlin-stdlib.jar",
        sha256 = "1ac10d64c98f420b80f6b54add4dad1f0bbf96a18c94ec3d3212035681741439",
    )
    for jar in jars:
        jar.wait()
    ctx.file("BUILD.bazel", 'filegroup(name = "sdk", srcs = glob(["*.jar"]), visibility = ["//visibility:public"])')

intellij_sdk = repository_rule(implementation = _sdk)
