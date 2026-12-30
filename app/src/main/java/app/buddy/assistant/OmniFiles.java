package app.buddy.assistant;

import com.omniroute.android.agent.WorkspaceFiles;
import com.omniroute.android.loop.ToolOutcome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * The chat's own files as one of Buddy's tool providers, beside the phone's and the browser's.
 *
 * Nothing here is a new mechanism. The tools appear in {@code listTools} and dispatch through {@code callTool} because
 * they are in {@link #NAMES} and {@code Tools} asks us first, which also gives them the switch, the per-run count, the
 * helper refusals, the step line and the picture without a line of our own. The confinement is Buddy's too: a path comes
 * in as a Linux path, {@code FilePlaces.fromLinux} puts it on this side, and {@code FilePlaces.entry} or
 * {@code FilePlaces.folder} decides whether it is anywhere a chat may look - the workspace, this chat's incoming files
 * and its attachments, canonicalised, with a link on the way refused.
 *
 * Two rules sit on top of that, and they are the whole of what this class decides:
 *
 * - **The {@code chats/} subtree is Buddy's record of every conversation, not this chat's.** Only this chat's own folder
 *   inside it is ours to open; another chat's folder is refused by name.
 * - **The work itself is {@code WorkspaceFiles}'.** It keeps its own canonical check as the inner guard, so a path that
 *   somehow got past Buddy's is refused again rather than read.
 *
 * **Writing asks, it never waits.** A tool cannot put a card up: buddy's approval is recorded when the user presses the
 * button on a {@code confirm} card and checked here at tool time, so the model is told to call {@code confirm} naming the
 * file first and this call then spends that approval - {@code Guard.takeApproval(false, path)}, which is false unless
 * there is an approval, it belongs to this caller and this run, it is younger than its window, and it names this path.
 * Creating a new file needs no card; replacing one, and every edit, does.
 */
final class OmniFiles {

    static final Set<String> NAMES = new HashSet<>(Arrays.asList(
            "file_read", "file_list", "file_search", "file_write", "file_edit"));

    private final BuddyCore svc;

    OmniFiles(BuddyCore svc) {
        this.svc = svc;
    }

    /** The tools' descriptions, for the agent. */
    static void list(JSONArray t) throws JSONException {
        t.put(Tools.tool("file_read",
                "Read a text file in this chat's own files, a range of lines at a time, with line numbers.",
                Tools.props().put("path", Tools.strProp("The file's full path, e.g. /root/.buddy/work/notes.txt"))
                        .put("from_line", Tools.intProp("Optional: the first line to read (default 1)"))
                        .put("max_lines", Tools.intProp("Optional: how many lines (default 2000)")),
                "path"));
        t.put(Tools.tool("file_list",
                "List a folder in this chat's own files: one line per entry, folders first, with sizes.",
                Tools.props().put("path", Tools.strProp("The folder's full path, e.g. /root/.buddy/work")),
                "path"));
        t.put(Tools.tool("file_search",
                "Find the files in this chat's own files whose text contains something, with the matching line. "
                        + "Stops at 100 matches and says so.",
                Tools.props().put("query", Tools.strProp("The text to look for"))
                        .put("path", Tools.strProp("Optional: the folder or file to search (default the whole workspace)")),
                "query"));
        t.put(Tools.tool("file_write",
                "Write a text file in this chat's own files, making the folders on the way if they are missing. A new file "
                        + "needs nothing first. Replacing a file that is already there needs the user's agreement: call "
                        + "confirm first with a summary that names the file's full path, or this is refused.",
                Tools.props().put("path", Tools.strProp("The file's full path, e.g. /root/.buddy/work/notes.txt"))
                        .put("content", Tools.strProp("The whole text the file should hold")),
                "path", "content"));
        t.put(Tools.tool("file_edit",
                "Replace one exact piece of a text file in this chat's own files. The text to find must be there once: "
                        + "not absent, not repeated. Needs the user's agreement every time: call confirm first with a "
                        + "summary that names the file's full path, or this is refused.",
                Tools.props().put("path", Tools.strProp("The file's full path"))
                        .put("find", Tools.strProp("The exact text to replace, as it appears in the file"))
                        .put("replace", Tools.strProp("The text to put in its place")),
                "path", "find", "replace"));
    }

    JSONObject call(String name, JSONObject a) throws Exception {
        final String chat = McpServer.CALLER_CHAT.get();
        try {
            final String asked = a.getString("path");
            Place place = place(chat, asked, "file_list".equals(name) || "file_search".equals(name));
            // (the approval is checked against the path the model wrote, which is the one the confirm card would name)
            WorkspaceFiles files = new WorkspaceFiles(place.root, (what, path) -> Guard.takeApproval(false, asked));
            ToolOutcome out;
            switch (name) {
                case "file_read":
                    out = files.read(place.rel, a.optInt("from_line", 1),
                            a.optInt("max_lines", WorkspaceFiles.DEFAULT_READ_LINES));
                    break;
                case "file_list":
                    out = files.list(place.rel);
                    break;
                case "file_write":
                    out = files.write(place.rel, a.getString("content"));
                    break;
                case "file_edit":
                    out = files.edit(place.rel, a.getString("find"), a.getString("replace"));
                    break;
                default:
                    out = files.search(a.getString("query"), place.rel);
                    break;
            }
            return Tools.text(out.getText());
        } catch (IOException e) {
            String why = e.getMessage();
            return Tools.text(why == null || why.trim().isEmpty() ? "That path could not be opened." : why);
        }
    }

    /** Where a path really is, and which of the chat's roots it belongs to. */
    private static final class Place {
        final File root;
        final String rel;

        Place(File root, String rel) {
            this.root = root;
            this.rel = rel;
        }
    }

    /**
     * Buddy's answer to "may this chat touch that", then the one rule of ours.
     *
     * dir: the tool acts on a folder (a folder inside a root, or a root itself); otherwise on one entry, which is taken
     * by name so a link is renamed or deleted as the link it is.
     */
    private Place place(String chat, String path, boolean dir) throws IOException {
        if (path == null || !path.startsWith("/")) {
            throw new IOException("Give the file's full path, starting with / (for example /root/.buddy/work/notes.txt).");
        }
        File raw = FilePlaces.fromLinux(svc, path);
        File real = dir ? FilePlaces.folder(svc, chat, raw) : FilePlaces.entry(svc, chat, raw);
        String rel = FilePlaces.projectOf(svc, real);
        if (rel != null && (rel.equals(FilePlaces.CHATS) || rel.startsWith(FilePlaces.CHATS + "/"))) {
            String own = ownFolder(chat);
            if (own == null || !(rel.equals(own) || rel.startsWith(own + "/"))) {
                throw new IOException("That folder belongs to another chat, so it was not opened: only this chat's own "
                        + "folder under chats/ is yours.");
            }
        }
        for (File root : FilePlaces.roots(svc, chat)) {
            File canon = root.getCanonicalFile();
            if (real.equals(canon) || FilePlaces.inside(real, canon)) {
                return new Place(canon, real.equals(canon) ? "." : real.getPath().substring(canon.getPath().length() + 1));
            }
        }
        throw new IOException("That path is outside this chat's files, so it was not touched.");
    }

    /** This chat's own folder in the workspace ("chats/name-ab12cd"), or null: not made for it, or a dev chat. */
    private String ownFolder(String chat) {
        if (chat == null) return null;
        ChatHub hub = ChatHub.get(svc);
        Sessions.Session ses = hub.sessions.find(chat);
        if (ses != null && !ses.parent.isEmpty()) ses = hub.sessions.find(ses.parent); // (a member goes by its chat)
        return ses != null && ses.ownFolder && FilePlaces.isOwnPath(ses.folder) && !hub.devFor(chat) ? ses.folder : null;
    }
}
