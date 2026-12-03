package lotus.kit;

import java.util.HashMap;
import java.util.Map;
import lotus.api.Color;

/**
 * VS Code's own default colours for the workbench keys {@link VsTheme} reads, for a light and a dark theme: what a
 * theme that does not set a key gets in VS Code (colorRegistry and the workbench parts). A theme file says only
 * what differs, so Light+ and Dark+ lean on these.
 */
final class VsDefaults {

    private VsDefaults() {
    }

    static Map<String, Color> of(boolean dark) {
        return dark ? DARK : LIGHT;
    }

    private static Map<String, Color> table(String... pairs) {
        var out = new HashMap<String, Color>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put(pairs[i], SyntaxTheme.colour(pairs[i + 1]).orElseThrow());
        }
        return Map.copyOf(out);
    }

    private static final Map<String, Color> LIGHT = table(
            "editor.background", "#FFFFFF", "editor.foreground", "#333333", "foreground", "#616161",
            "descriptionForeground", "#717171", "focusBorder", "#0090F1", "errorForeground", "#A1260D",
            "sideBar.background", "#F3F3F3", "titleBar.activeBackground", "#DDDDDD", "activityBar.background", "#2C2C2C",
            "statusBar.background", "#007ACC", "editorWidget.background", "#F3F3F3", "menu.background", "#FFFFFF",
            "dropdown.background", "#FFFFFF", "dropdown.border", "#CECECE", "input.background", "#FFFFFF",
            "input.border", "#CECECE", "panel.border", "#80808059", "editorGroup.border", "#E7E7E7",
            "sideBar.border", "#80808059", "button.background", "#007ACC", "button.foreground", "#FFFFFF",
            "button.secondaryBackground", "#5F6A79", "button.secondaryForeground", "#FFFFFF",
            "badge.background", "#C4C4C4", "badge.foreground", "#333333", "list.hoverBackground", "#E8E8E8",
            "list.activeSelectionBackground", "#0060C0", "list.activeSelectionForeground", "#FFFFFF",
            "list.inactiveSelectionBackground", "#E4E6F1", "tab.activeBackground", "#FFFFFF",
            "tab.activeForeground", "#333333", "tab.inactiveForeground", "#33333399",
            "editor.selectionBackground", "#ADD6FF", "editorLineNumber.foreground", "#237893",
            "editorIndentGuide.background1", "#D3D3D3", "editorError.foreground", "#E51400",
            "editorWarning.foreground", "#BF8803", "editorInfo.foreground", "#1A85FF",
            "gitDecoration.addedResourceForeground", "#587C0C", "textLink.foreground", "#006AB1");

    private static final Map<String, Color> DARK = table(
            "editor.background", "#1E1E1E", "editor.foreground", "#D4D4D4", "foreground", "#CCCCCC",
            "descriptionForeground", "#CCCCCCB3", "focusBorder", "#007FD4", "errorForeground", "#F48771",
            "sideBar.background", "#252526", "titleBar.activeBackground", "#3C3C3C", "activityBar.background", "#333333",
            "statusBar.background", "#007ACC", "editorWidget.background", "#252526", "menu.background", "#252526",
            "dropdown.background", "#3C3C3C", "dropdown.border", "#3C3C3C", "input.background", "#3C3C3C",
            "input.border", "#3C3C3C", "panel.border", "#80808059", "editorGroup.border", "#444444",
            "sideBar.border", "#80808059", "button.background", "#0E639C", "button.foreground", "#FFFFFF",
            "button.secondaryBackground", "#3A3D41", "button.secondaryForeground", "#FFFFFF",
            "badge.background", "#4D4D4D", "badge.foreground", "#FFFFFF", "list.hoverBackground", "#2A2D2E",
            "list.activeSelectionBackground", "#04395E", "list.activeSelectionForeground", "#FFFFFF",
            "list.inactiveSelectionBackground", "#37373D", "tab.activeBackground", "#1E1E1E",
            "tab.activeForeground", "#FFFFFF", "tab.inactiveForeground", "#FFFFFF80",
            "editor.selectionBackground", "#264F78", "editorLineNumber.foreground", "#858585",
            "editorIndentGuide.background1", "#404040", "editorError.foreground", "#F14C4C",
            "editorWarning.foreground", "#CCA700", "editorInfo.foreground", "#3794FF",
            "gitDecoration.addedResourceForeground", "#81B88B", "textLink.foreground", "#3794FF");
}
