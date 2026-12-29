package app.buddy.assistant;

/** Hand-written, more detailed versions of the most used objects (24x24 path data). */
final class WhiteboardDetail {

    private WhiteboardDetail() {
    }

    static String[] get(String name) {
        switch (name) {
            case "laptop":
                return new String[]{"M4 4 H20 V16 H4 Z", "M5.2 5.2 H18.8 V14.8 H5.2 Z", "M1.5 18 H22.5 L21.5 20 H2.5 Z",
                        "M10 18 H14", "M7 8 H13", "M7 10 H16", "M7 12 H11"};
            case "smartphone":
                return new String[]{"M7 2 H17 Q18.5 2 18.5 3.5 V20.5 Q18.5 22 17 22 H7 Q5.5 22 5.5 20.5 V3.5 Q5.5 2 7 2 Z",
                        "M7 5 H17 V18 H7 Z", "M10.5 3.5 H13.5", "M11 20 H13", "M8.5 7 H11 V9.5 H8.5 Z",
                        "M13 7 H15.5 V9.5 H13 Z", "M8.5 11.5 H11 V14 H8.5 Z"};
            case "house":
                return new String[]{"M2 11 L12 3 L22 11", "M4.5 9.5 V21 H19.5 V9.5", "M10 21 V15 H14 V21",
                        "M6.5 12.5 H9 V15 H6.5 Z", "M15 12.5 H17.5 V15 H15 Z", "M7.75 12.5 V15", "M16.25 12.5 V15",
                        "M16 6.2 V3.5 H18 V7.8", "M1 21 H23"};
            case "car":
                return new String[]{"M2 16 V12.5 L5 11.5 L8 7 H16 L19 11.5 L22 12.5 V16 H19.5", "M14.5 16 H9.5",
                        "M4.5 16 H2", "M8.7 8.2 H11.5 V11.3 H6.7 Z", "M12.8 8.2 H15.3 L17.3 11.3 H12.8 Z",
                        "M4.5 16 a2.5 2.5 0 1 0 5 0 a2.5 2.5 0 1 0 -5 0", "M14.5 16 a2.5 2.5 0 1 0 5 0 a2.5 2.5 0 1 0 -5 0",
                        "M13 13 H14.5"};
            case "user":
                return new String[]{"M8 7.5 a4 4.5 0 1 0 8 0 a4 4.5 0 1 0 -8 0", "M8.2 6 Q12 7.5 15.8 5.5",
                        "M10.3 8 H10.4", "M13.6 8 H13.7", "M10.5 10 Q12 11 13.5 10",
                        "M4 22 V19 Q4 14.5 9.5 14 L12 16.5 L14.5 14 Q20 14.5 20 19 V22"};
            default:
                return null;
        }
    }
}
