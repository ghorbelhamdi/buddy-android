package app.buddy.assistant;

/** What an agent is told of a tool that failed. Plain Java, so tools/tool-error-test.sh runs it on a computer. */
final class ToolError {
    private ToolError() {
    }

    /** The error in its own words; one that has none is named, with the tool (or call) it stopped. */
    static String said(Throwable e, String tool) {
        String own = e.getMessage();
        if (own != null && !own.trim().isEmpty()) return own;
        String type = e.getClass().getSimpleName();
        return (type.isEmpty() ? e.getClass().getName() : type) + " in " + tool;
    }
}
