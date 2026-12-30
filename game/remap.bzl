"Jar mappings"

def _resources(_os, _inputs):
    return {"cpu": 3, "memory": 1024}

def _remap(ctx):
    inputs = [ctx.file.src, ctx.file.mappings, ctx.file.intermediary]
    if ctx.file.classpath:
        inputs.append(ctx.file.classpath)
    args = ctx.actions.args()
    args.add(ctx.file.mappings)
    args.add(ctx.file.intermediary)
    args.add(ctx.attr.source)
    args.add(ctx.attr.destination)
    args.add(ctx.outputs.out)
    args.add(ctx.file.src)
    if ctx.file.classpath:
        args.add(ctx.file.classpath)
    ctx.actions.run(
        executable = ctx.executable._tool,
        inputs = inputs,
        outputs = [ctx.outputs.out],
        arguments = [args],
        resource_set = _resources,
        mnemonic = "RemapJar",
        progress_message = "Remapping %{label}",
    )

_remap_jar = rule(
    implementation = _remap,
    attrs = {
        "src": attr.label(allow_single_file = [".jar"], mandatory = True),
        "classpath": attr.label(allow_single_file = [".jar"]),
        "destination": attr.string(mandatory = True),
        "intermediary": attr.label(allow_single_file = True, mandatory = True),
        "mappings": attr.label(allow_single_file = True, mandatory = True),
        "out": attr.output(mandatory = True),
        "source": attr.string(mandatory = True),
        "_tool": attr.label(default = "//game:remap", cfg = "exec", executable = True),
    },
)

def remap(game, name, src, source, destination, out = None, classpath = None):
    repo = "@mc_" + game + "//:"
    _remap_jar(
        name = name,
        src = src,
        source = source,
        destination = destination,
        classpath = classpath,
        mappings = repo + "mappings.txt",
        intermediary = repo + "intermediary.jar",
        out = out or name + ".jar",
        visibility = ["//:__subpackages__"],
    )
    return ":" + name
