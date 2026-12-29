package app.buddy.assistant;

/** Position the compact original panel around its free-floating external-screen anchor. */
final class DesktopBubbleLayout {
    private DesktopBubbleLayout() {}

    static int clamp(int value, int lower, int upper) {
        return Math.max(lower, Math.min(value, Math.max(lower, upper)));
    }

    static int[] panel(int width, int height, int anchorX, int anchorY,
                       int maxWidth, int maxHeight, int bubble, int margin) {
        int w = Math.max(1, Math.min(maxWidth, width - 2 * margin));
        int available = Math.max(1, height - 2 * margin);
        int desired = Math.min(maxHeight, available);
        int below = height - (anchorY + bubble + margin) - margin;
        int above = anchorY - 2 * margin;
        int y;
        int h;
        if (below >= desired) {
            h = desired;
            y = anchorY + bubble + margin;
        } else if (above >= desired) {
            h = desired;
            y = anchorY - margin - h;
        } else {
            // On a very short display allow overlap rather than collapsing the chat to a sliver.
            h = desired;
            y = below >= above ? anchorY + bubble + margin : anchorY - margin - h;
        }
        int x = clamp(anchorX, margin, width - w - margin);
        return new int[]{x, clamp(y, margin, height - h - margin), w, h};
    }
}
