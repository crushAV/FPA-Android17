package fun.fpa.utils.axml.utils;

import java.io.IOException;

/**
 * 负责EndNameSpaceChunk相关逻辑。
 */
public class EndNameSpaceChunk extends Chunk<EndNameSpaceChunk.H> {

    private final StartNameSpaceChunk start;

    /**
     * 负责H相关逻辑。
     */
    public class H extends Chunk.NodeHeader {
        /**
         * 初始化H实例。
         */
        public H() {
            super(ChunkType.XmlEndNamespace);
            size = 0x18;
        }
    }

    /**
     * 初始化EndNameSpaceChunk实例。
     */
    public EndNameSpaceChunk(Chunk parent, StartNameSpaceChunk start) {
        super(parent);
        this.start = start;
    }

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        start.writeEx(w);
    }

}
