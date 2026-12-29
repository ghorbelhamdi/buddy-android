package app.buddy.assistant;

/** Run by tools/projects-layout-test.sh. */
public final class ProjectsLayoutTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    public static void main(String[] args) {
        shortcutRules();
        chatInclusionRules();
        orderingAndTimestamps();
        System.out.println((failed == 0 ? "PASS" : "FAIL") + " ProjectsLayout: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void shortcutRules() {
        // Spec 9.1 & 9.12: the shortcut is offered beside Chats on standard screens; narrow screens and large font
        // scales fall back to an icon-only control that never crowds or overlaps the Chats title.
        check("standard phone (411dp @1.0) shows label", ProjectsLayout.shortcutShowsLabel(411, 1.0f));
        check("medium phone (360dp @1.0) shows label", ProjectsLayout.shortcutShowsLabel(360, 1.0f));
        check("large font on medium phone (360dp @1.3) still fits label", ProjectsLayout.shortcutShowsLabel(360, 1.3f));
        check("narrow phone (320dp) uses icon-only", !ProjectsLayout.shortcutShowsLabel(320, 1.0f));
        check("narrow phone (359dp) uses icon-only", !ProjectsLayout.shortcutShowsLabel(359, 1.0f));
        check("large font scale 1.5 uses icon-only", !ProjectsLayout.shortcutShowsLabel(411, 1.5f));
        check("largest font scale 2.0 uses icon-only", !ProjectsLayout.shortcutShowsLabel(600, 2.0f));
        check("unconfigured tiny screen (0dp) uses icon-only", !ProjectsLayout.shortcutShowsLabel(0, 1.0f));
        check("touch target is never below 48dp", ProjectsLayout.MIN_TOUCH_DP >= 48 && ProjectsLayout.ICON_ONLY_WIDTH_DP >= 48);
        check("icon-only width always at least 48dp", ProjectsLayout.shortcutWidthDp(false, 100) >= 48);
        check("label width grows with label words (font scale)", ProjectsLayout.shortcutWidthDp(true, 120)
                > ProjectsLayout.shortcutWidthDp(true, 70));
        // On a 320dp-wide screen, a ~90dp Chats title with largeTitle paddings leaves room; icon-only needs just 48dp.
        int rowInnerDp320 = 320 - 20 /* Chats start */ - 12 /* row end */;
        int chatsTitleDp = 96;
        int leftForShortcut320 = rowInnerDp320 - chatsTitleDp - 8 /* gap */;
        check("icon-only shortcut fits narrow 320dp row beside Chats", ProjectsLayout.shortcutFits(leftForShortcut320, false, 80));
        int leftForShortcut411 = 411 - 20 - 12 - chatsTitleDp - 8;
        check("label shortcut fits standard 411dp row beside Chats", ProjectsLayout.shortcutFits(leftForShortcut411, true, 72));
    }

    private static void chatInclusionRules() {
        // Project detail: assigned top-level non-incognito chats, whatever their pin/archive/empty-message state.
        check("assigned normal chat shows in its project", ProjectsLayout.showsInProject(true, false, "P1", "P1"));
        check("unassigned chat does NOT appear in a project (stays in Chats list)",
                !ProjectsLayout.showsInProject(true, false, null, "P1"));
        check("chat assigned to another project does not appear here", !ProjectsLayout.showsInProject(true, false, "P2", "P1"));
        check("incognito chat never shows in a project even if a ref existed", !ProjectsLayout.showsInProject(true, true, "P1", "P1"));
        check("helper/member chat (parent non-empty) never shows in a project", !ProjectsLayout.showsInProject(false, false, "P1", "P1"));
        check("canAssign allows normal chats, refuses helpers and incognito",
                ProjectsLayout.canAssign(true, false) && !ProjectsLayout.canAssign(true, true) && !ProjectsLayout.canAssign(false, false));

        // Add chats sheet: unassigned chats only (chats in other projects move via Move to…).
        check("Add chats offers an unassigned normal chat", ProjectsLayout.offersForAdd(true, false, null));
        check("Add chats does not re-offer a chat already assigned", !ProjectsLayout.offersForAdd(true, false, "P1"));
        check("Add chats never offers incognito or helper chats",
                !ProjectsLayout.offersForAdd(true, true, null) && !ProjectsLayout.offersForAdd(false, false, null));
    }

    private static void orderingAndTimestamps() {
        check("archived resting chats go to the Archived section (ChatLists semantics)", ProjectsLayout.inArchivedSection(true, false));
        check("archived but working chats stay in the active list (ChatLists working rule)", !ProjectsLayout.inArchivedSection(true, true));
        check("active non-archived chats stay in the main project list", !ProjectsLayout.inArchivedSection(false, false));
        check("pinned comes before unpinned even when older", ProjectsLayout.compareChatOrder(true, 100, false, 999) < 0
                && ProjectsLayout.compareChatOrder(false, 999, true, 100) > 0);
        check("within same pinned state, most recently updated comes first",
                ProjectsLayout.compareChatOrder(false, 200, false, 100) < 0
                        && ProjectsLayout.compareChatOrder(true, 50, true, 60) > 0);
        check("lastActivity reflects newest of project edit and chat activity",
                ProjectsLayout.lastActivity(500, 900) == 900 && ProjectsLayout.lastActivity(1200, 900) == 1200);
    }
}
