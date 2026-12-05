package fun.fpa.patcher;

/**
 * 负责PatchProgressItem相关逻辑。
 */
public class PatchProgressItem {
    public final int stageId;
    public final String title;
    public int status;

    /**
     * 初始化PatchProgressItem实例。
     */
    public PatchProgressItem(int stageId, String title, int status) {
        this.stageId = stageId;
        this.title = title;
        this.status = status;
    }
}

