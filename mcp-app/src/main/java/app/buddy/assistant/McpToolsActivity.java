package app.buddy.assistant;

import android.content.Context;
import android.os.Bundle;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * Buddy MCP → Tools: each thing agents can do with the screen, on or off. It holds for every app and chat that uses the
 * screen through this app; Buddy Code has switches of its own for these tools, which can only take more away.
 */
public final class McpToolsActivity extends McpScreen {
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout c = column(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 24));
        c.addView(top(getString(R.string.tools_title)), full());
        list = column(this);
        c.addView(list, below(12));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(c);
        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(BG);
        page.setFitsSystemWindows(true);
        page.addView(sv);
        setContentView(protect(page)); // only the user decides here, never an agent
        render();
    }

    /** Only the user's taps here change a switch, so it is drawn once. */
    @Override
    void render() {
        if (list.getChildCount() > 0) return;
        LinearLayout g = card();
        for (Map.Entry<String, JSONObject> t : tools(this).entrySet()) {
            String tool = t.getKey();
            addToGroup(this, g, toggle(t.getValue().optString("label", tool), t.getValue().optString("info"), ToolSwitch.on(this, tool),
                    on -> ToolSwitch.set(this, tool, on)), 16);
        }
        list.addView(g, full());
    }

    /** The tools there are, each with its name and what it does in the user's language ("label", "info"). */
    static Map<String, JSONObject> tools(Context c) {
        JSONArray all = new JSONArray();
        Map<String, JSONObject> out = new LinkedHashMap<>();
        try {
            new ScreenTools(ScreenHost.get(), null).list(all); // (made for no service: it can list the tools, and run none)
            for (int i = 0; i < all.length(); i++) out.put(all.getJSONObject(i).getString("name"), ToolProvider.meta(all.getJSONObject(i)));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return out;
    }
}
