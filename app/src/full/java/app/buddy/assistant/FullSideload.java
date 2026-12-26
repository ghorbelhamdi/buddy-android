package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;

/** The full Buddy's own updates, from its GitHub releases (Updates), and the tools only it has (SideloadTools). */
final class FullSideload implements Sideload {
    private final ToolProvider tools = new SideloadTools();

    @Override
    public void maybeCheck(Context c) {
        Updates.maybeCheck(c);
    }

    @Override
    public boolean openUpdateSheet(Activity a) {
        Updates.showSheet(a);
        return true;
    }

    @Override
    public void setNotices(Context c, boolean on) {
        Prefs.setUpdateNotices(c, on);
        if (!on) Updates.cancel(c);
        else Prefs.setUpdateNotified(c, ""); // notify again about a version muted before
    }

    @Override
    public String[] newer() throws Exception {
        Updates.Release r = Updates.latest();
        return r.newer() ? new String[]{r.version, r.brief()} : null;
    }

    @Override
    public ToolProvider tools() {
        return tools;
    }
}
