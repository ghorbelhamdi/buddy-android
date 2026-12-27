package app.buddy.assistant;

import java.util.Arrays;
import java.util.List;

/**
 * Curated free remote MCP servers and connectors (no LinkedIn) that can be added or removed from Settings → MCP servers.
 * Remote HTTP servers with no key connect directly via McpServers; service connectors pre-fill Buddy's editor with
 * clear notes on free PAT or Google OAuth setup.
 */
final class McpCatalog {
    enum Kind {
        /** Public remote Streamable HTTP MCP requiring no API key. Works immediately. */
        REMOTE_FREE,
        /** Service connector requiring a free Personal Access Token (PAT) or Google OAuth 2.0. */
        CONNECTOR
    }

    static final class Entry {
        final String id;
        final String title;
        final String url;
        final String badge;
        final String description;
        final Kind kind;
        /** Optional shell command to run inside Buddy's Linux to expose this stdio server on 127.0.0.1. */
        final String command;
        /** Optional setup guidance shown in the add/info sheet. */
        final String setupNote;

        Entry(String id, String title, String url, String badge, String description, Kind kind,
              String command, String setupNote) {
            this.id = id;
            this.title = title;
            this.url = url;
            this.badge = badge;
            this.description = description;
            this.kind = kind;
            this.command = command;
            this.setupNote = setupNote;
        }
    }

    static final List<Entry> REMOTE_FREE = Arrays.asList(
            new Entry("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", "No key",
                    "Read wiki structure, docs, and ask questions about any public GitHub repository.",
                    Kind.REMOTE_FREE, null, "Free public Streamable HTTP endpoint. No API key or sign-in required."),
            new Entry("microsoft_learn", "Microsoft Learn", "https://learn.microsoft.com/api/mcp", "No key",
                    "Search official Microsoft documentation, fetch full articles, and retrieve code samples.",
                    Kind.REMOTE_FREE, null, "Free public Streamable HTTP endpoint. No API key required."),
            new Entry("context7", "Context7", "https://mcp.context7.com/mcp", "No key",
                    "Look up current library and framework documentation directly while coding.",
                    Kind.REMOTE_FREE, null, "Free tier works over Streamable HTTP. Optional key only for higher limits."),
            new Entry("aisense", "AiSense Tools", "https://aisenseapi.com/mcp", "No key",
                    "General public utility, workflow, and task-queue tools for agents.",
                    Kind.REMOTE_FREE, null, "Free open Streamable HTTP endpoint. No account or API key required.")
    );

    static final List<Entry> CONNECTORS = Arrays.asList(
            new Entry("github", "GitHub", "https://api.githubcopilot.com/mcp/", "PAT / Sign-in",
                    "Repositories, issues, pull requests, and code search via GitHub's official remote MCP.",
                    Kind.CONNECTOR, null,
                    "GitHub's MCP server doesn't allow anonymous OAuth registration. Tap 'Sign in in browser' (uses Buddy's GitHub device sign-in when Linux is installed), or tap 'Create token in browser' to generate a free PAT and paste it under 'Edit or add manually'."),
            new Entry("gmail", "Gmail", "http://127.0.0.1:8021/mcp", "OAuth",
                    "Search, read, and draft Gmail messages via open-source Google Workspace MCP.",
                    Kind.CONNECTOR,
                    "npx -y supergateway --stdio \"npx -y @foreverworks/mcp-google\" --outputTransport streamableHttp --host 127.0.0.1 --port 8021",
                    "Requires free Google Cloud OAuth 2.0 credentials. Start the local bridge in Buddy's Linux, complete Google sign-in once, then tap Add."),
            new Entry("google_calendar", "Google Calendar", "http://127.0.0.1:8022/mcp", "OAuth",
                    "List, search, create, and update calendar events via Google Workspace MCP.",
                    Kind.CONNECTOR,
                    "npx -y supergateway --stdio \"npx -y @foreverworks/mcp-google\" --outputTransport streamableHttp --host 127.0.0.1 --port 8022",
                    "Requires free Google Cloud OAuth 2.0 credentials. Start the local bridge in Buddy's Linux, complete Google sign-in once, then tap Add."),
            new Entry("google_drive", "Cloud Storage (Google Drive)", "http://127.0.0.1:8023/mcp", "OAuth",
                    "Search, read, and organize Google Drive files and docs via Google Workspace MCP.",
                    Kind.CONNECTOR,
                    "npx -y supergateway --stdio \"npx -y @foreverworks/mcp-google\" --outputTransport streamableHttp --host 127.0.0.1 --port 8023",
                    "Requires free Google Cloud OAuth 2.0 credentials. For self-hosted cloud storage, you can also add a WebDAV/Nextcloud MCP URL directly."),
            new Entry("youtube_studio", "YouTube Studio (Creator)", "http://127.0.0.1:8024/mcp", "OAuth",
                    "Manage uploads, metadata, and channel details with your Google account.",
                    Kind.CONNECTOR,
                    "npx -y supergateway --stdio \"npx -y @foreverworks/mcp-google\" --outputTransport streamableHttp --host 127.0.0.1 --port 8024",
                    "Requires free Google OAuth with YouTube scopes.")
    );

    private McpCatalog() {
    }
}
