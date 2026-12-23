package app.buddy.assistant;

/**
 * What a chat message is: the user's, an agent's answer, a step, an error or a note. It is chat data, so it lives on
 * its own and not in the bubble, which Buddy Code doesn't have. Saved chats hold the name (Sessions writes
 * kind.name() and reads it back with valueOf), so the names must never change; the order is saved nowhere.
 */
enum Kind { USER, BUDDY, STEP, ERROR, NOTE }
