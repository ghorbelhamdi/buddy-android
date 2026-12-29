package app.buddy.assistant;

/**
 * Pure-Java layout and inclusion rules for conversation Projects (no Android imports: tools/projects-layout-test.sh).
 *
 * Homepage shortcut: a compact folder + "Projects" control on the Chats heading row, on the right. It shows its
 * words when the screen is wide enough and the font scale moderate; otherwise just the folder icon, always with a
 * content description and at least a 48×48dp touch target. Its row shares the horizontal line with "Chats" (which
 * keeps largeTitle and ellipsizes rather than ever overlapping).
 *
 * Which chats a project shows (documented relation to MainActivity.ChatLists on the Chats home):
 * - The Chats homepage itself (ChatLists: working, pinned, recent, archived separate, search) is left completely
 *   unchanged: projects are an extra way to organise chats, never a filter that removes a chat from Chats or search.
 *   Unassigned chats are simply absent from the assignments map and stay in Chats exactly as before.
 * - Project detail lists every top-level, non-incognito chat assigned to this project. As in ChatLists, a chat that
 *   is archived and not running sits in its own "Archived" section at the bottom (newest first); all other assigned
 *   chats sit in the main list above it, pinned first then most recently active first. Unlike Chats' recent list,
 *   brand-new chats with no messages yet ARE shown (so a chat just started in a project is immediately visible there).
 *   Pin and archive flags themselves are only read, never changed by Projects.
 * - "Add chats" offers top-level, non-incognito chats that are currently in NO project (chats already in another
 *   project move through the chat menu's Project/Move to row, or Remove first).
 * - Helper/member chats (parent non-empty) and incognito chats are never offered or assigned.
 */
final class ProjectsLayout {
    static final int MIN_TOUCH_DP = 48;
    static final int ICON_DP = 20;
    static final int GAP_DP = 8;
    static final int PAD_H_DP = 10;
    /** Icon-only shortcut width: at least the 48dp touch target. */
    static final int ICON_ONLY_WIDTH_DP = 48;

    private ProjectsLayout() {
    }

    /** Whether the shortcut shows "Projects" beside its folder icon on a screen of screenWidthDp and fontScale. */
    static boolean shortcutShowsLabel(int screenWidthDp, float fontScale) {
        return screenWidthDp >= 360 && fontScale > 0f && fontScale <= 1.3f;
    }

    /** Width in dp the shortcut asks for (always wraps content; height is at least MIN_TOUCH_DP). */
    static int shortcutWidthDp(boolean showsLabel, int labelWidthDp) {
        if (!showsLabel) return ICON_ONLY_WIDTH_DP;
        return Math.max(ICON_ONLY_WIDTH_DP, PAD_H_DP * 2 + ICON_DP + GAP_DP + Math.max(0, labelWidthDp));
    }

    /** True when the shortcut of this width fits in the room left on the Chats heading row after its margins. */
    static boolean shortcutFits(int availableForShortcutDp, boolean showsLabel, int labelWidthDp) {
        return availableForShortcutDp >= shortcutWidthDp(showsLabel, labelWidthDp);
    }

    /** May this chat be put in a project at all? Never helpers/members or incognito chats. */
    static boolean canAssign(boolean parentless, boolean incognito) {
        return parentless && !incognito;
    }

    /** Does project detail list this chat? All assigned top-level non-incognito chats, pinned/archived/new included. */
    static boolean showsInProject(boolean parentless, boolean incognito, String assignedProjectId, String projectId) {
        return canAssign(parentless, incognito) && projectId != null && projectId.equals(assignedProjectId);
    }

    /** Does the "Add chats" sheet offer this chat? Only unassigned top-level non-incognito chats. */
    static boolean offersForAdd(boolean parentless, boolean incognito, String assignedProjectId) {
        return canAssign(parentless, incognito) && assignedProjectId == null;
    }

    /** Section inside project detail: archived and resting goes under "Archived", like ChatLists' archived list. */
    static boolean inArchivedSection(boolean archived, boolean running) {
        return archived && !running;
    }

    /** Comparator value for two chats in a project: pinned first, then newest updated first. Negative = a first. */
    static int compareChatOrder(boolean aPinned, long aUpdated, boolean bPinned, long bUpdated) {
        int p = Boolean.compare(bPinned, aPinned);
        return p != 0 ? p : Long.compare(bUpdated, aUpdated);
    }

    /** "Updated …" timestamp for a project row: latest of its own edit and its chats' activity. */
    static long lastActivity(long projectUpdatedAt, long maxChatUpdated) {
        return Math.max(projectUpdatedAt, maxChatUpdated);
    }
}
