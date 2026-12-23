package app.buddy.assistant;

/** Stand-in for tools/prompt-diff.sh: "@service/model" as Buddy writes a chat's model. */
class Providers {
    static final class P {
        final String id;

        P(String id) {
            this.id = id;
        }
    }

    static P of(String ref) {
        return new P(ref.substring(1, ref.indexOf('/')));
    }

    static String model(String ref) {
        return ref.substring(ref.indexOf('/') + 1);
    }
}
