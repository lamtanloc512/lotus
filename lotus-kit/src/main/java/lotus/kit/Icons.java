package lotus.kit;

import java.util.Locale;
import lotus.api.Icon;

/**
 * Line icons from Lucide (lucide.dev, ISC licence, see {@code lotus-kit/NOTICE}), the set the Auvyx
 * components use through shadcn/ui: 24-unit paths stroked 2 units wide. Show one with {@code
 * ui.icon(Icons.FOLDER).size(16)}; its colour is the text colour unless set. Generated from
 * lucide-static 1.86.0 {@code icon-nodes.json}; circles, lines and rects are written as paths.
 */
public final class Icons {

  private Icons() {}

  /** Lucide {@code chevron-right}. */
  public static final Icon CHEVRON_RIGHT = Icon.lucide("chevron-right", "m9 18 6-6-6-6");

  /** Lucide {@code chevron-down}. */
  public static final Icon CHEVRON_DOWN = Icon.lucide("chevron-down", "m6 9 6 6 6-6");

  /** Lucide {@code crosshair}. */
  public static final Icon CROSSHAIR =
      Icon.lucide(
          "crosshair",
          "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z",
          "M22 12h-4",
          "M6 12H2",
          "M12 6V2",
          "M12 22v-4");

  /** Lucide {@code folder}. */
  public static final Icon FOLDER =
      Icon.lucide(
          "folder",
          "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2"
              + " 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z");

  /** Lucide {@code folder-open}. */
  public static final Icon FOLDER_OPEN =
      Icon.lucide(
          "folder-open",
          "m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0"
              + " 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0"
              + " 1 2 2v2");

  /** Lucide {@code file}. */
  public static final Icon FILE =
      Icon.lucide(
          "file",
          "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1"
              + " 20 8v12a2 2 0 0 1-2 2z",
          "M14 2v5a1 1 0 0 0 1 1h5");

  /** Lucide {@code file-text}. */
  public static final Icon FILE_TEXT =
      Icon.lucide(
          "file-text",
          "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1"
              + " 20 8v12a2 2 0 0 1-2 2z",
          "M14 2v5a1 1 0 0 0 1 1h5",
          "M10 9H8",
          "M16 13H8",
          "M16 17H8");

  /** Lucide {@code file-code}. */
  public static final Icon FILE_CODE =
      Icon.lucide(
          "file-code",
          "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1"
              + " 20 8v12a2 2 0 0 1-2 2z",
          "M14 2v5a1 1 0 0 0 1 1h5",
          "M10 12.5 8 15l2 2.5",
          "m14 12.5 2 2.5-2 2.5");

  /** Lucide {@code file-braces}. */
  public static final Icon FILE_BRACES =
      Icon.lucide(
          "file-braces",
          "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1"
              + " 20 8v12a2 2 0 0 1-2 2z",
          "M14 2v5a1 1 0 0 0 1 1h5",
          "M10 12a1 1 0 0 0-1 1v1a1 1 0 0 1-1 1 1 1 0 0 1 1 1v1a1 1 0 0 0 1 1",
          "M14 18a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1 1 1 0 0 1-1-1v-1a1 1 0 0 0-1-1");

  /** Lucide {@code file-image}. */
  public static final Icon FILE_IMAGE =
      Icon.lucide(
          "file-image",
          "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1"
              + " 20 8v12a2 2 0 0 1-2 2z",
          "M14 2v5a1 1 0 0 0 1 1h5",
          "M8 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
          "m20 17-1.296-1.296a2.41 2.41 0 0 0-3.408 0L9 22");

  /** Lucide {@code braces}. */
  public static final Icon BRACES =
      Icon.lucide(
          "braces",
          "M8 3H7a2 2 0 0 0-2 2v5a2 2 0 0 1-2 2 2 2 0 0 1 2 2v5c0 1.1.9 2 2 2h1",
          "M16 21h1a2 2 0 0 0 2-2v-5c0-1.1.9-2 2-2a2 2 0 0 1-2-2V5a2 2 0 0 0-2-2h-1");

  /** Lucide {@code hash}. */
  public static final Icon HASH =
      Icon.lucide("hash", "M4 9L20 9", "M4 15L20 15", "M10 3L8 21", "M16 3L14 21");

  /** Lucide {@code terminal}. */
  public static final Icon TERMINAL = Icon.lucide("terminal", "M12 19h8", "m4 17 6-6-6-6");

  /** Lucide {@code x}. */
  public static final Icon X = Icon.lucide("x", "M18 6 6 18", "m6 6 12 12");

  /** Lucide {@code search}. */
  public static final Icon SEARCH =
      Icon.lucide("search", "m21 21-4.34-4.34", "M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0");

  /** Lucide {@code plus}. */
  public static final Icon PLUS = Icon.lucide("plus", "M5 12h14", "M12 5v14");

  /** Lucide {@code save}. */
  public static final Icon SAVE =
      Icon.lucide(
          "save",
          "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2"
              + " 0 0 1 2-2z",
          "M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7",
          "M7 3v4a1 1 0 0 0 1 1h7");

  /** Lucide {@code panel-left}. */
  public static final Icon PANEL_LEFT =
      Icon.lucide(
          "panel-left",
          "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2Z",
          "M9 3v18");

  /** Lucide {@code settings}. */
  public static final Icon SETTINGS =
      Icon.lucide(
          "settings",
          "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33"
              + " 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319"
              + " 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0"
              + " 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0"
              + " 3.319-1.915",
          "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0");

  /** Lucide {@code server}: two racks, each with a light. */
  public static final Icon SERVER =
      Icon.lucide(
          "server",
          "M4 2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z",
          "M4 14h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2z",
          "M6 6h.01",
          "M6 18h.01");

  /** Lucide {@code circle}. */
  public static final Icon CIRCLE =
      Icon.lucide("circle", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0");

  /** Lucide {@code circle-plus}: start something new. */
  public static final Icon CIRCLE_PLUS =
      Icon.lucide("circle-plus", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "M8 12h8", "M12 8v8");

  /** Lucide {@code circle-x}: an error. */
  public static final Icon CIRCLE_X =
      Icon.lucide("circle-x", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "m15 9-6 6", "m9 9 6 6");

  /** Lucide {@code loader-circle}: three quarters of a ring, which {@link Kit#spinner} turns. */
  public static final Icon LOADER_CIRCLE =
      Icon.lucide("loader-circle", "M21 12a9 9 0 1 1-6.219-8.56");

  /** Lucide {@code dot}. */
  public static final Icon DOT = Icon.lucide("dot", "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0");

  /** Lucide {@code star}: the outline, for what can be starred. */
  public static final Icon STAR =
      Icon.lucide(
          "star",
          "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595"
              + " 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611"
              + " 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396"
              + " 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16"
              + " 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z");

  /** Lucide {@code star}, filled: what is starred. */
  public static final Icon STAR_FILLED =
      Icon.filled(
          "star-filled",
          24,
          "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595"
              + " 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611"
              + " 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396"
              + " 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16"
              + " 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z");

  /** Lucide {@code sliders-horizontal}. */
  public static final Icon SLIDERS_HORIZONTAL =
      Icon.lucide(
          "sliders-horizontal",
          "M10 5H3",
          "M12 19H3",
          "M14 3v4",
          "M16 17v4",
          "M21 12h-9",
          "M21 19h-5",
          "M21 5h-7",
          "M8 10v4",
          "M8 12H3");

  /** Lucide {@code play}: run. */
  public static final Icon PLAY =
      Icon.lucide(
          "play",
          "M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z");

  /** Lucide {@code text-cursor}: the selection and its carets. */
  public static final Icon TEXT_CURSOR =
      Icon.lucide(
          "text-cursor",
          "M17 22h-1a4 4 0 0 1-4-4V6a4 4 0 0 1 4-4h1",
          "M7 22h1a4 4 0 0 0 4-4v-1",
          "M7 2h1a4 4 0 0 1 4 4v1");

  /** Lucide {@code eye}: shown. */
  public static final Icon EYE =
      Icon.lucide(
          "eye",
          "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0"
              + " 0 1-19.876 0",
          "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6");

  /** Lucide {@code eye-off}: hidden. */
  public static final Icon EYE_OFF =
      Icon.lucide(
          "eye-off",
          "M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575 1 1 0 0 1 0 .696 10.747 10.747 0 0"
              + " 1-1.444 2.49",
          "M14.084 14.158a3 3 0 0 1-4.242-4.242",
          "M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151 1 1 0 0 1 0-.696 10.75 10.75 0 0 1"
              + " 4.446-5.143",
          "m2 2 20 20");

  /** Lucide {@code check}. */
  public static final Icon CHECK = Icon.lucide("check", "M20 6 9 17l-5-5");

  /** Lucide {@code copy}. */
  public static final Icon COPY =
      Icon.lucide(
          "copy",
          "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2Z",
          "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2");

  /** Lucide {@code trash}. */
  public static final Icon TRASH =
      Icon.lucide(
          "trash",
          "M10 11v6",
          "M14 11v6",
          "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6",
          "M3 6h18",
          "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2");

  /** Lucide {@code refresh-cw}. */
  public static final Icon REFRESH =
      Icon.lucide(
          "refresh-cw",
          "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8",
          "M21 3v5h-5",
          "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16",
          "M8 16H3v5");

  /** Lucide {@code arrow-left}. */
  public static final Icon ARROW_LEFT = Icon.lucide("arrow-left", "m12 19-7-7 7-7", "M19 12H5");

  /** Lucide {@code arrow-right}. */
  public static final Icon ARROW_RIGHT = Icon.lucide("arrow-right", "M5 12h14", "m12 5 7 7-7 7");

  /** Lucide {@code ellipsis}. */
  public static final Icon ELLIPSIS =
      Icon.lucide(
          "ellipsis",
          "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
          "M18 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
          "M4 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0");

  /** Lucide {@code menu}. */
  public static final Icon MENU = Icon.lucide("menu", "M4 5h16", "M4 12h16", "M4 19h16");

  /** Lucide {@code git-branch}. */
  public static final Icon GIT_BRANCH =
      Icon.lucide(
          "git-branch",
          "M15 6a9 9 0 0 0-9 9V3",
          "M15 6a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
          "M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0");

  /** Lucide {@code git-commit-horizontal}. */
  public static final Icon GIT_COMMIT =
      Icon.lucide(
          "git-commit-horizontal", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M3 12h6", "M15 12h6");

  /** Lucide {@code git-pull-request}. */
  public static final Icon GIT_PULL_REQUEST =
      Icon.lucide(
          "git-pull-request",
          "M15 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
          "M3 6a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
          "M13 6h3a2 2 0 0 1 2 2v7",
          "M6 9v12");

  /** Lucide {@code message-square}. */
  public static final Icon MESSAGE_SQUARE =
      Icon.lucide(
          "message-square", "M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z");

  /** Lucide {@code minus}. */
  public static final Icon MINUS = Icon.lucide("minus", "M5 12h14");

  /** Lucide {@code history}. */
  public static final Icon HISTORY =
      Icon.lucide(
          "history",
          "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
          "M3 3v5h5",
          "M12 7v5l4 2");

  /** Lucide {@code undo-2}. */
  public static final Icon UNDO =
      Icon.lucide(
          "undo-2", "M9 14L4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11");

  /** Lucide {@code info}. */
  public static final Icon INFO =
      Icon.lucide("info", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "M12 16v-4", "M12 8h.01");

  /** Lucide {@code triangle-exclamation-point}. */
  public static final Icon WARNING =
      Icon.lucide(
          "triangle-exclamation-point",
          "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3",
          "M12 9v4",
          "M12 17h.01");

  /** Lucide {@code list}. */
  public static final Icon LIST =
      Icon.lucide("list", "M3 5h.01", "M3 12h.01", "M3 19h.01", "M8 5h13", "M8 12h13", "M8 19h13");

  /** Lucide {@code list-tree}. */
  public static final Icon LIST_TREE =
      Icon.lucide(
          "list-tree",
          "M21 12h-8",
          "M21 6H8",
          "M21 18h-8",
          "M3 6v4c0 1.1.9 2 2 2h3",
          "M3 10v6c0 1.1.9 2 2 2h3");

  /** Lucide {@code sun}. */
  public static final Icon SUN =
      Icon.lucide(
          "sun",
          "M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0",
          "M12 2v2",
          "M12 20v2",
          "m4.93 4.93 1.41 1.41",
          "m17.66 17.66 1.41 1.41",
          "M2 12h2",
          "M20 12h2",
          "m6.34 17.66-1.41 1.41",
          "m19.07 4.93-1.41 1.41");

  /** Lucide {@code moon}. */
  public static final Icon MOON =
      Icon.lucide(
          "moon",
          "M20.985 12.486a9 9 0 1 1-9.473-9.472c.405-.022.617.46.402.803a6 6 0 0 0 8.268"
              + " 8.268c.344-.215.825-.004.803.401");

  /** Lucide {@code type}. */
  public static final Icon TYPE =
      Icon.lucide("type", "M12 4v16", "M4 7V5a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v2", "M9 20h6");

  /** Lucide {@code sparkles}: the agent. */
  public static final Icon SPARKLES =
      Icon.lucide(
          "sparkles",
          "M9.937 15.5A2 2 0 0 0 8.5 14.063l-6.135-1.582a.5.5 0 0 1 0-.962L8.5 9.936A2 2 0 0 0"
              + " 9.937 8.5l1.582-6.135a.5.5 0 0 1 .963 0L14.063 8.5A2 2 0 0 0 15.5 9.937l6.135"
              + " 1.581a.5.5 0 0 1 0 .964L15.5 14.063a2 2 0 0 0-1.437 1.437l-1.582 6.135a.5.5 0 0"
              + " 1-.963 0z",
          "M20 3v4",
          "M22 5h-4",
          "M4 17v2",
          "M5 18H3");

  /** Lucide {@code file-plus}: a new file. */
  public static final Icon FILE_PLUS =
      Icon.lucide(
          "file-plus",
          "M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z",
          "M14 2v4a2 2 0 0 0 2 2h4",
          "M9 15h6",
          "M12 18v-6");

  /** Lucide {@code lock}: read-only. */
  public static final Icon LOCK =
      Icon.lucide(
          "lock",
          "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z",
          "M7 11V7a5 5 0 0 1 10 0v4");

  /** Lucide {@code pin}: keep. */
  public static final Icon PIN =
      Icon.lucide(
          "pin",
          "M12 17v5",
          "M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0"
              + " 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0"
              + " 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z");

  /** Lucide {@code scissors}: cut. */
  public static final Icon SCISSORS =
      Icon.lucide(
          "scissors",
          "M3 6a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
          "M8.12 8.12 12 12",
          "M20 4 8.12 15.88",
          "M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
          "M14.8 14.8 20 20");

  /** Lucide {@code clipboard}: paste. */
  public static final Icon CLIPBOARD =
      Icon.lucide(
          "clipboard",
          "M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z",
          "M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2");

  /** Lucide {@code arrow-down}: back to the newest output. */
  public static final Icon ARROW_DOWN = Icon.lucide("arrow-down", "M12 5v14", "m19 12-7 7-7-7");

  /** Lucide {@code arrow-up}: send. */
  public static final Icon ARROW_UP = Icon.lucide("arrow-up", "m5 12 7-7 7 7", "M12 19V5");

  /** Lucide {@code square}: stop. */
  public static final Icon SQUARE =
      Icon.lucide(
          "square", "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z");

  /** Lucide {@code bot}: a sub-agent. */
  public static final Icon BOT =
      Icon.lucide(
          "bot",
          "M12 8V4H8",
          "M6 8h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z",
          "M2 14h2",
          "M20 14h2",
          "M15 13v2",
          "M9 13v2");

  /** Lucide {@code paperclip}: attach. */
  public static final Icon PAPERCLIP =
      Icon.lucide(
          "paperclip",
          "M13.234 20.252 21 12.3",
          "m16 6-8.414 8.586a2 2 0 0 0 0 2.828 2 2 0 0 0 2.828 0l8.414-8.586a4 4 0 0 0 0-5.656 4 4"
              + " 0 0 0-5.656 0l-8.415 8.585a6 6 0 1 0 8.486 8.486");

  /** Lucide {@code hand}: ask first. */
  public static final Icon HAND =
      Icon.lucide(
          "hand",
          "M18 11V6a2 2 0 0 0-2-2a2 2 0 0 0-2 2",
          "M14 10V4a2 2 0 0 0-2-2a2 2 0 0 0-2 2v2",
          "M10 10.5V6a2 2 0 0 0-2-2a2 2 0 0 0-2 2v8",
          "M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.86-5.99-2.34l-3.6-3.6a2 2 0 0 1"
              + " 2.83-2.82L7 15");

  /** Lucide {@code pencil}: edit. */
  public static final Icon PENCIL =
      Icon.lucide(
          "pencil",
          "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0"
              + " .623.622l4.353-1.32a2 2 0 0 0 .83-.497z",
          "m15 5 4 4");

  /** Lucide {@code zap}: on its own. */
  public static final Icon ZAP =
      Icon.lucide(
          "zap",
          "M4 14a1 1 0 0 1-.78-1.63l9.9-10.2a.5.5 0 0 1 .86.46l-1.92 6.02A1 1 0 0 0 13 10h7a1 1 0 0"
              + " 1 .78 1.63l-9.9 10.2a.5.5 0 0 1-.86-.46l1.92-6.02A1 1 0 0 0 11 14z");

  /**
   * A ring {@code fraction} full, from the top, clockwise: the part of something used, as a context
   * window. Draw it over {@link #ring(double) ring(1)} in a fainter colour for the track.
   */
  public static Icon ring(double fraction) {
    double f = Math.clamp(fraction, 0, 1);
    if (f >= 0.999) {
      return Icon.lucide("ring", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18");
    }
    double a = 2 * Math.PI * f;
    double x = 12 + 9 * Math.sin(a);
    double y = 12 - 9 * Math.cos(a);
    return Icon.lucide(
        "ring", String.format(Locale.ROOT, "M12 3A9 9 0 %d 1 %.3f %.3f", f > 0.5 ? 1 : 0, x, y));
  }

  /** Lucide {@code panel-right}: the right-hand panel. */
  public static final Icon PANEL_RIGHT =
      Icon.lucide(
          "panel-right",
          "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
          "M15 3v18");

  /** Lucide {@code panel-bottom}: the panel under the editor. */
  public static final Icon PANEL_BOTTOM =
      Icon.lucide(
          "panel-bottom",
          "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
          "M3 15h18");

  /** Lucide {@code columns-2}: panes side by side. */
  public static final Icon COLUMNS_2 =
      Icon.lucide(
          "columns-2",
          "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
          "M12 3v18");

  /** Lucide {@code columns-3}: three panes side by side. */
  public static final Icon COLUMNS_3 =
      Icon.lucide(
          "columns-3",
          "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
          "M9 3v18",
          "M15 3v18");

  /** Lucide {@code rows-2}: panes one above the other. */
  public static final Icon ROWS_2 =
      Icon.lucide(
          "rows-2",
          "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
          "M3 12h18");

  /** Lucide {@code chevrons-down-up}: collapse every group. */
  public static final Icon CHEVRONS_DOWN_UP =
      Icon.lucide("chevrons-down-up", "m7 20 5-5 5 5", "m7 4 5 5 5-5");

  /** Lucide {@code chevrons-up-down}: expand every group. */
  public static final Icon CHEVRONS_UP_DOWN =
      Icon.lucide("chevrons-up-down", "m7 15 5 5 5-5", "m7 9 5-5 5 5");

  /** Lucide {@code chevrons-right}: take this side over the other, as a diff's divider does. */
  public static final Icon CHEVRONS_RIGHT =
      Icon.lucide("chevrons-right", "m6 17 5-5-5-5", "m13 17 5-5-5-5");

  /** Lucide {@code package}: a box with its lid folded, for a plugin. */
  public static final Icon PACKAGE =
      Icon.lucide(
          "package",
          "M11 21.73a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2"
              + " 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73z",
          "M12 22V12",
          "m3.3 7 7.703 4.734a2 2 0 0 0 1.994 0L20.7 7",
          "m7.5 4.27 9 5.15");
}
