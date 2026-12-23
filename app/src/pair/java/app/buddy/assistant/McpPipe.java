package app.buddy.assistant;

import java.io.IOException;

/** One direction of the connection between Buddy Code and Buddy MCP (see McpProtocol). */
interface McpPipe {
    /**
     * Returns once Android has queued the message, and never waits for the other app. Throws when it was not delivered,
     * which doesn't mean that the other app has died: it can also have no room for more messages right now.
     */
    void send(int code, long id, byte[] bytes) throws IOException;

    /** The process at the other end still lives. */
    boolean alive();
}
