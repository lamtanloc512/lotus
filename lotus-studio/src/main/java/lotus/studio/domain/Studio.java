package lotus.studio.domain;

import java.util.Objects;
import java.util.Optional;
import lotus.api.Platform;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.studio.domain.commands.Commands;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.extensions.ExtensionsPanel;
import lotus.studio.domain.filegit.FileHistory;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.git.GitState;
import lotus.studio.domain.lsp.LspState;
import lotus.studio.domain.markdown.Preview;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.outline.OutlinePage;
import lotus.studio.domain.quickopen.QuickOpen;
import lotus.studio.domain.search.Finding;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.tasks.Tasks;
import lotus.studio.domain.terminal.Terminals;
import lotus.studio.domain.theme.Picker;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.workspace.Workbench;

/**
 * Everything Lotus Studio shows: the whole state, one value. Each feature keeps its part here.
 * Value type.
 *
 * @param settings what the user set
 * @param systemDark whether the system is in dark mode, which Follow system follows
 * @param imported the look read from the theme file the settings name, once read
 * @param picker Select Color Theme, while it is open
 * @param folder the folder panel
 * @param editors the files open in the editor
 * @param commands the key map and the command palette
 * @param quickOpen Go to File: the folder's index and the finder
 * @param encoding Reopen or Save with Encoding, while it is open
 * @param terminals the terminal panel under the editor
 * @param tasks the task runner
 * @param find the find bar and the project search
 * @param notice a line for the user, or empty
 * @param settingsPage the Settings page, while it is open
 * @param workbench what is kept to leave the window and find it again
 * @param git what git says of the open folder and files, and the Git page
 * @param lsp what the language servers give: problems, popups, places visited
 * @param preview the Markdown preview beside the editor
 * @param extensions the extensions picker (Open VSX or the installed ones), while open
 * @param sidebar whether the sidebar (the folder panel, the Git or the Search page) is shown
 * @param project what the open folder's {@code .lotuspad/settings.json} sets over the user's
 *     settings ({@link #inUse})
 * @param menu the right-click menu open over the window, or empty
 * @param goToLine what is typed in Go to Line's bar, while it is open
 * @param tabSyntax the syntax colours read from a tab's theme file (Use Tab's Theme for Syntax
 *     Colours), worn over the look's
 * @param outlinePage the sidebar's Outline page
 * @param history the commits of a file listed over the editor (View File History), while open
 */
public record Studio(
    Settings settings,
    boolean systemDark,
    Optional<Look> imported,
    Optional<Picker> picker,
    Folder folder,
    Editors editors,
    Commands commands,
    QuickOpen quickOpen,
    Optional<EncodingPicker> encoding,
    Terminals terminals,
    Tasks tasks,
    Finding find,
    String notice,
    Optional<SettingsPage> settingsPage,
    Workbench workbench,
    GitState git,
    LspState lsp,
    Preview preview,
    Optional<ExtensionsPanel> extensions,
    boolean sidebar,
    Layer project,
    Optional<ContextMenu> menu,
    Optional<String> goToLine,
    Optional<SyntaxTheme> tabSyntax,
    OutlinePage outlinePage,
    Optional<FileHistory> history) {

  public Studio {
    Objects.requireNonNull(settings, "settings");
    Objects.requireNonNull(imported, "imported");
    Objects.requireNonNull(picker, "picker");
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(editors, "editors");
    Objects.requireNonNull(commands, "commands");
    Objects.requireNonNull(quickOpen, "quickOpen");
    Objects.requireNonNull(encoding, "encoding");
    Objects.requireNonNull(terminals, "terminals");
    Objects.requireNonNull(tasks, "tasks");
    Objects.requireNonNull(find, "find");
    Objects.requireNonNull(notice, "notice");
    Objects.requireNonNull(settingsPage, "settingsPage");
    Objects.requireNonNull(workbench, "workbench");
    Objects.requireNonNull(git, "git");
    Objects.requireNonNull(lsp, "lsp");
    Objects.requireNonNull(preview, "preview");
    Objects.requireNonNull(extensions, "extensions");
    Objects.requireNonNull(project, "project");
    Objects.requireNonNull(menu, "menu");
    Objects.requireNonNull(goToLine, "goToLine");
    Objects.requireNonNull(tabSyntax, "tabSyntax");
    Objects.requireNonNull(outlinePage, "outlinePage");
    Objects.requireNonNull(history, "history");
  }

  /** The state at launch, with the keys of {@code platform}. */
  public static Studio initial(Settings settings, boolean systemDark, Platform platform) {
    return new Studio(
        settings,
        systemDark,
        Optional.empty(),
        Optional.empty(),
        Folder.NONE,
        Editors.NONE,
        Commands.initial(platform),
        QuickOpen.NONE,
        Optional.empty(),
        Terminals.NONE,
        Tasks.NONE,
        Finding.NONE,
        "",
        Optional.empty(),
        Workbench.NONE,
        GitState.NONE,
        LspState.NONE,
        Preview.NONE,
        Optional.empty(),
        true,
        Layer.EMPTY,
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        OutlinePage.NONE,
        Optional.empty());
  }

  /**
   * The syntax colours editors wear: those a tab's theme file gave ({@link #tabSyntax}), else the
   * look's.
   */
  public SyntaxTheme syntax() {
    return tabSyntax.orElseGet(() -> look().syntax());
  }

  /** The look worn: what the settings name, Modern while a theme file is not read. */
  public Look look() {
    var modern = Look.modern(systemDark);
    return switch (settings.theme()) {
      case ThemeChoice.Auto a -> modern;
      case ThemeChoice.Bundled(var id) -> Look.bundled(id).orElse(modern);
      case ThemeChoice.Imported i -> imported.orElse(modern);
    };
  }

  public Studio settings(Settings s) {
    return new Studio(
        s,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio imported(Optional<Look> l) {
    return new Studio(
        settings,
        systemDark,
        l,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio picker(Optional<Picker> p) {
    return new Studio(
        settings,
        systemDark,
        imported,
        p,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio notice(String n) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        n,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio editors(Editors e) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        e,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio folder(Folder f) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        f,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio commands(Commands c) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        c,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio quickOpen(QuickOpen q) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        q,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio encoding(Optional<EncodingPicker> p) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        p,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio terminals(Terminals t) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        t,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio tasks(Tasks t) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        t,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio find(Finding f) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        f,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio settingsPage(Optional<SettingsPage> p) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        p,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio workbench(Workbench w) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        w,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio git(GitState g) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        g,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio lsp(LspState l) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        l,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio preview(Preview p) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        p,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio extensions(Optional<ExtensionsPanel> x) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        x,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio sidebar(boolean shown) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        shown,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio project(Layer p) {
    return p.equals(project)
        ? this
        : new Studio(
            settings,
            systemDark,
            imported,
            picker,
            folder,
            editors,
            commands,
            quickOpen,
            encoding,
            terminals,
            tasks,
            find,
            notice,
            settingsPage,
            workbench,
            git,
            lsp,
            preview,
            extensions,
            sidebar,
            p,
            menu,
            goToLine,
            tabSyntax,
            outlinePage,
            history);
  }

  public Studio menu(Optional<ContextMenu> x) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        x,
        goToLine,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio goToLine(Optional<String> x) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        x,
        tabSyntax,
        outlinePage,
        history);
  }

  public Studio tabSyntax(Optional<SyntaxTheme> x) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        x,
        outlinePage,
        history);
  }

  public Studio outlinePage(OutlinePage x) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        x,
        history);
  }

  public Studio history(Optional<FileHistory> x) {
    return new Studio(
        settings,
        systemDark,
        imported,
        picker,
        folder,
        editors,
        commands,
        quickOpen,
        encoding,
        terminals,
        tasks,
        find,
        notice,
        settingsPage,
        workbench,
        git,
        lsp,
        preview,
        extensions,
        sidebar,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        x);
  }

  /**
   * The settings in use: the user's, with what the open folder's settings set over them ({@link
   * Layer#over}). The user's alone are what is written back.
   */
  public Settings inUse() {
    return project.over(settings);
  }
}
