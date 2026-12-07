package vn.thcbot.music.model;

/**
 * Queue repeat mode.
 */
public enum LoopMode {
    OFF("Tắt"),
    TRACK("Lặp bài hiện tại"),
    QUEUE("Lặp cả hàng đợi");

    private final String labelVi;

    LoopMode(String labelVi) {
        this.labelVi = labelVi;
    }

    public String labelVi() {
        return labelVi;
    }
}
