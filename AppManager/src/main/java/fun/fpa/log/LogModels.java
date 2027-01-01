package fun.fpa.log;

import java.util.Objects;

/**
 * 负责LogModels相关逻辑。
 */
public final class LogModels {
    /**
     * 初始化LogModels实例。
     */
    private LogModels() {
    }

    /**
     * 负责LogSourceItem相关逻辑。
     */
    public static final class LogSourceItem {
        public final String id;
        public final String displayName;
        public final boolean framework;

        /**
         * 初始化LogSourceItem实例。
         */
        LogSourceItem(String id, String displayName, boolean framework) {
            this.id = id;
            this.displayName = displayName;
            this.framework = framework;
        }
    }

    /**
     * 负责LogEntryItem相关逻辑。
     */
    public static final class LogEntryItem {
        public final long stableId;
        public final String timestamp;
        public final String content;
        public boolean expanded;

        /**
         * 初始化LogEntryItem实例。
         */
        LogEntryItem(long stableId, String timestamp, String content) {
            this.stableId = stableId;
            this.timestamp = timestamp;
            this.content = content;
        }

        /**
         * 获取PreviewText相关信息。
         */
        public String getPreviewText() {
            if (content == null) {
                return "";
            }
            return content;
        }

        /**
         * 处理equals相关逻辑。
         */
        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof LogEntryItem other)) {
                return false;
            }
            return stableId == other.stableId;
        }

        /**
         * 判断是否具备hCode相关条件。
         */
        @Override
        public int hashCode() {
            return Objects.hash(stableId);
        }
    }
}

