package app.buddy.assistant;

/**
 * What a chat's next message runs on: its agent, model and effort now, or the ones picked while it works, which take over
 * when that is done (ChatHub.switchLater). Plain Java, so tools/nextagent-test.sh checks it on a computer; Models.next
 * makes a chat's.
 */
final class NextAgent {
    /** actual: the model the agent said it uses ("" when it hasn't). */
    final String agent, model, effort, actual;

    NextAgent(String agent, String model, String effort, String actual) {
        this.agent = agent;
        this.model = model == null ? "" : model;
        this.effort = effort == null ? "" : effort;
        this.actual = actual == null ? "" : actual;
    }

    /**
     * now: what the chat has. before: the agent it was switched away from, while a switch back finds its choices again
     * (null: none). agent, model, effort: the waiting pick, agent "" when nothing waits, the others null where none was
     * picked. As ChatHub.switchNow does it.
     */
    static NextAgent of(NextAgent now, NextAgent before, String agent, String model, String effort) {
        if (agent.isEmpty()) return now;
        NextAgent from = agent.equals(now.agent) ? now : before != null && agent.equals(before.agent) ? before
                : new NextAgent(agent, "", "", "");
        return new NextAgent(agent, model != null ? model : from.model, effort != null ? effort : from.effort, from.actual);
    }
}
