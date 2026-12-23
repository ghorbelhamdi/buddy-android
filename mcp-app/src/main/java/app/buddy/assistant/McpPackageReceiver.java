package app.buddy.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** An app was uninstalled, or its data was cleared: it has to ask the user anew. Android wakes this app for both. */
public final class McpPackageReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String what = intent.getAction();
        if (!Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(what) && !Intent.ACTION_PACKAGE_DATA_CLEARED.equals(what)) return;
        Uri app = intent.getData();
        if (app == null) return;
        McpScreenHost.pairs().remove(app.getSchemeSpecificPart());
        if (McpScreenHost.pairs().all().isEmpty()) McpNotice.accessOn(c); // (nobody left who needs the screen access)
    }
}
