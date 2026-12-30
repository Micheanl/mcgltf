package github.micheanl.mcgltf.idea;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.RunContentExecutor;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessHandlerFactory;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.jetbrains.annotations.NotNull;

public final class BuildAction extends DumbAwareAction {
    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        var project = event.getProject();
        event.getPresentation().setEnabledAndVisible(project != null && supports(project)
                && TrustedProjects.isProjectTrusted(project));
    }

    static boolean supports(Project project) {
        var root = project.getBasePath();
        return root != null && Files.isRegularFile(Path.of(root, "MODULE.bazel"))
                && Files.isRegularFile(Path.of(root, "game", "versions.bzl"));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        var project = event.getProject();
        if (project == null || project.getBasePath() == null || !TrustedProjects.isProjectTrusted(project)) {
            return;
        }
        var root = Path.of(project.getBasePath());
        var targets = targets();
        select(project, "MCglTF", List.copyOf(targets.keySet()), name -> {
            var actions = targets.get(name);
            select(project, name, List.copyOf(actions.keySet()), action -> {
                FileDocumentManager.getInstance().saveAllDocuments();
                var command = new GeneralCommandLine("bazel")
                        .withParameters(actions.get(action).split(" "))
                        .withWorkingDirectory(root);
                ApplicationManager.getApplication().executeOnPooledThread(() -> run(project, name, command));
            });
        });
    }

    private static void select(Project project, String title, List<String> items, Consumer<String> select) {
        if (items.size() == 1) {
            select.accept(items.getFirst());
            return;
        }
        JBPopupFactory.getInstance().createPopupChooserBuilder(items)
                .setTitle(title)
                .setNamerForFiltering(item -> item)
                .setItemChosenCallback(select::accept)
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    private static Map<String, Map<String, String>> targets() {
        var targets = new LinkedHashMap<String, Map<String, String>>();
        try (var stream = Objects.requireNonNull(BuildAction.class.getResourceAsStream("/mcgltf.tsv"))) {
            new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().forEach(line -> {
                String[] row = line.split("\t");
                targets.computeIfAbsent(row[0], key -> new LinkedHashMap<>()).put(row[1], row[2]);
            });
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return targets;
    }

    private static void run(Project project, String name, GeneralCommandLine command) {
        var application = ApplicationManager.getApplication();
        try {
            var process = ProcessHandlerFactory.getInstance().createProcessHandler(command);
            application.invokeLater(() -> {
                if (project.isDisposed()) {
                    process.destroyProcess();
                } else {
                    new RunContentExecutor(project, process).withTitle("MCglTF · " + name).run();
                }
            });
        } catch (ExecutionException exception) {
            application.invokeLater(() -> Messages.showErrorDialog(project, exception.getMessage(), "MCglTF"));
        }
    }
}
