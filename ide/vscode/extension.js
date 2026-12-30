const vscode = require("vscode");
const { readFile, access } = require("node:fs/promises");
const { join } = require("node:path");

async function build() {
  const folders = vscode.workspace.workspaceFolders;
  if (!folders?.length || !vscode.workspace.isTrusted) return;

  const folder =
    folders.length === 1
      ? folders[0]
      : await vscode.window.showWorkspaceFolderPick();
  if (!folder) return;
  const cwd = folder.uri.fsPath;
  try {
    await access(join(cwd, "game", "versions.bzl"));
    await access(join(cwd, "MODULE.bazel"));
  } catch {
    await vscode.window.showErrorMessage("Open the MCglTF workspace first.");
    return;
  }

  const data = await readFile(join(__dirname, "mcgltf.tsv"), "utf8");
  const targets = new Map();
  for (const row of data.trim().split("\n")) {
    const [name, label, command] = row.split("\t");
    if (!targets.has(name)) targets.set(name, []);
    targets.get(name).push({ label, command });
  }
  const name = await vscode.window.showQuickPick([...targets.keys()], {
    title: "MCglTF",
  });
  if (!name) return;
  const actions = targets.get(name);
  const item =
    actions.length === 1
      ? actions[0]
      : await vscode.window.showQuickPick(actions, { title: name });
  if (!item || !(await vscode.workspace.saveAll(false))) return;

  const task = new vscode.Task(
    { type: "mcgltf", command: item.command },
    folder,
    `${name} · ${item.label}`,
    "MCglTF",
    new vscode.ProcessExecution("bazel", item.command.split(" "), { cwd }),
  );
  if (item.command.startsWith("build ")) task.group = vscode.TaskGroup.Build;
  await vscode.tasks.executeTask(task);
}

exports.activate = () => {
  const registration = vscode.commands.registerCommand("mcgltf.build", build);
  exports.deactivate = () => registration.dispose();
};
