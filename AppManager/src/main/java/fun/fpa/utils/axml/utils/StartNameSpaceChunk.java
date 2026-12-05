package fun.fpa.utils.axml.utils;

import java.io.IOException;

/**
 * 负责StartNameSpaceChunk相关逻辑。
 */
public class StartNameSpaceChunk extends Chunk<StartNameSpaceChunk.H> {

    /**
     * 初始化StartNameSpaceChunk实例。
     */
    public StartNameSpaceChunk(Chunk parent) {
        super(parent);
    }

    /**
     * 负责H相关逻辑。
     */
    public class H extends Chunk.NodeHeader{
        /**
         * 初始化H实例。
         */
        public H() {
            super(ChunkType.XmlStartNamespace);
            size = 0x18;
        }
    }

    public String prefix;
    public String uri;

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        w.write(stringIndex(null,prefix));
        w.write(stringIndex(null,uri));
    }

}
