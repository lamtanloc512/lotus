package lotus.studio.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.kit.Fonts;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.bots.Crew;
import lotus.studio.domain.commands.Commands;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.encoding.EncodingPicker;
import lotus.studio.domain.extensions.ExtensionsPanel;
import lotus.studio.domain.filegit.FileHistory;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.git.GitState;
import lotus.studio.domain.inline.InlineAssist;
import lotus.studio.domain.lsp.LspState;
import lotus.studio.domain.markdown.Preview;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.outline.OutlinePage;
import lotus.studio.domain.pickers.Pickers;
import lotus.studio.domain.quickopen.QuickOpen;
import lotus.studio.domain.review.Review;
import lotus.studio.domain.search.Finding;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.setup.Setup;
import lotus.studio.domain.tasks.Tasks;
import lotus.studio.domain.terminal.Terminals;
import lotus.studio.domain.theme.Picker;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.toasts.Toasts;
import lotus.studio.domain.window.Sidebars;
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
 * @param sidebarWidth the sidebar's width in logical pixels, {@link Sidebars#MIN} to {@link
 *     Sidebars#MAX}
 * @param project what the open folder's {@code .lotuspad/settings.json} sets over the user's
 *     settings ({@link #inUse})
 * @param menu the right-click menu open over the window, or empty
 * @param goToLine what is typed in Go to Line's bar, while it is open
 * @param tabSyntax the syntax colours read from a tab's theme file (Use Tab's Theme for Syntax
 *     Colours), worn over the look's
 * @param outlinePage the sidebar's Outline page
 * @param history the commits of a file listed over the editor (View File History), while open
 * @param toasts the notifications in the corner of the window
 * @param pickers the title bar's project, worktree and branch pickers, and the projects kept
 * @param agent the sessions with the coding agent
 * @param review one session's changes under review, while the panel is open
 * @param setup Skills &amp; MCP: what the setup store holds for the open folder, the switches, and
 *     the MCP server being added or edited
 * @param inline Inline Assist under way in the shown file, while it is
 * @param crew the bots, each session's overrides, and the bot the dialog edits (ADR 0076)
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
    int sidebarWidth,
    Layer project,
    Optional<ContextMenu> menu,
    Optional<String> goToLine,
    Optional<SyntaxTheme> tabSyntax,
    OutlinePage outlinePage,
    Optional<FileHistory> history,
    Toasts toasts,
    Pickers pickers,
    Agent agent,
    Optional<Review> review,
    Setup setup,
    Optional<InlineAssist> inline,
    Crew crew) {

  public Studio {
    Objects.requireNonNull(settings, "settings");
    Objects.requireNonNull(imported, "imported");
    sidebarWidth = Sidebars.clamp(sidebarWidth);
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
    Objects.requireNonNull(toasts, "toasts");
    Objects.requireNonNull(pickers, "pickers");
    Objects.requireNonNull(agent, "agent");
    Objects.requireNonNull(review, "review");
    Objects.requireNonNull(setup, "setup");
    Objects.requireNonNull(inline, "inline");
    Objects.requireNonNull(crew, "crew");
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
        Sidebars.WIDTH,
        Layer.EMPTY,
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        OutlinePage.NONE,
        Optional.empty(),
        Toasts.NONE,
        Pickers.NONE,
        Agent.starting("", Session.Mode.ASK),
        Optional.empty(),
        Setup.NONE,
        Optional.empty(),
        Crew.NONE);
  }

  /**
   * The syntax colours editors wear: those a tab's theme file gave ({@link #tabSyntax}), else the
   * look's.
   */
  public SyntaxTheme syntax() {
    return tabSyntax.orElseGet(() -> look().syntax());
  }

  /**
   * The look worn: what the settings name, Modern while a theme file is not read, in the UI font
   * and at the UI font size the settings in use name ({@link #uiFonts}, {@code ui_font_size}). Law:
   * while those are unchanged, the same instance, so its theme can key memos by identity.
   */
  public Look look() {
    var modern = Look.modern(systemDark);
    var base =
        switch (settings.theme()) {
          case ThemeChoice.Auto a -> modern;
          case ThemeChoice.Bundled(var id) -> Look.bundled(id).orElse(modern);
          case ThemeChoice.Imported i -> imported.orElse(modern);
        };
    var o = inUse().options();
    var key = new Worn(base, uiFonts(o.text("ui_font_family")), o.integer("ui_font_size") / 14f);
    var last = WORN.get();
    if (last != null && last.key().equals(key)) {
      return last.look();
    }
    var look = base.with(key.fonts(), key.scale());
    WORN.set(new WornLook(key, look));
    return look;
  }

  /**
   * What {@link #look} is made from: the base look, the UI fonts and the type scale. Equal when the
   * base is the same instance and the fonts and scale are equal.
   */
  private record Worn(Look base, Fonts fonts, float scale) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Worn(var b, var f, var s)
          && b == base
          && f.equals(fonts)
          && Float.compare(s, scale) == 0;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(base) * 31 + fonts.hashCode();
    }
  }

  private record WornLook(Worn key, Look look) {}

  /**
   * The last look worn with what it was made from, so that {@link #look} gives the same instance
   * while those are equal: views key their memos on the theme's identity.
   */
  private static final AtomicReference<WornLook> WORN = new AtomicReference<>();

  /**
   * The workbench's fonts for {@code ui_font_family} {@code family}: the system's for an empty one
   * or {@code system}, the bundled Auvyx faces for {@code auvyx}, else that family with the
   * system's monospaced font for code. Code keeps its own font ({@code buffer_font_family}).
   */
  public static Fonts uiFonts(String family) {
    var system = Theme.light().fonts();
    var f = family.strip();
    if (f.isEmpty()) {
      return system;
    }
    return switch (f.toLowerCase(Locale.ROOT)) {
      case "auvyx" -> Fonts.auvyx();
      case "system" -> system;
      default -> new Fonts(f, system.mono(), f);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
  }

  public Studio notice(String n) {
    n = n.strip().lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("");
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
  }

  /**
   * This state with the sidebar {@code width} wide, kept within {@link Sidebars#MIN} and {@link
   * Sidebars#MAX}.
   */
  public Studio sidebarWidth(int width) {
    return Sidebars.clamp(width) == sidebarWidth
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
            Sidebars.clamp(width),
            project,
            menu,
            goToLine,
            tabSyntax,
            outlinePage,
            history,
            toasts,
            pickers,
            agent,
            review,
            setup,
            inline,
            crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
            sidebarWidth,
            p,
            menu,
            goToLine,
            tabSyntax,
            outlinePage,
            history,
            toasts,
            pickers,
            agent,
            review,
            setup,
            inline,
            crew);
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
        sidebarWidth,
        project,
        x,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        x,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        x,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        x,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        x,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
  }

  public Studio toasts(Toasts t) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        t,
        pickers,
        agent,
        review,
        setup,
        inline,
        crew);
  }

  public Studio pickers(Pickers x) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        x,
        agent,
        review,
        setup,
        inline,
        crew);
  }

  public Studio agent(Agent a) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        a,
        review,
        setup,
        inline,
        crew);
  }

  /** One session's changes under review, or none. */
  public Studio review(Optional<Review> r) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        r,
        setup,
        inline,
        crew);
  }

  /** Skills &amp; MCP: what the store holds for the open folder, the switches and the dialog. */
  public Studio setup(Setup x) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        x,
        inline,
        crew);
  }

  /**
   * The settings in use: the user's, with what the open folder's settings set over them ({@link
   * Layer#over}). The user's alone are what is written back.
   */
  public Settings inUse() {
    return project.over(settings);
  }

  /** Inline Assist under way, or (empty) none. */
  public Studio inline(Optional<InlineAssist> x) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        x,
        crew);
  }

  /** With the bots {@code c} (ADR 0076). */
  public Studio crew(Crew c) {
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
        sidebarWidth,
        project,
        menu,
        goToLine,
        tabSyntax,
        outlinePage,
        history,
        toasts,
        pickers,
        agent,
        review,
        setup,
        inline,
        c);
  }
}
