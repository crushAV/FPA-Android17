package fun.fpa.utils.axml.utils;

import java.io.IOException;

/**
 * 负责EndTagChunk相关逻辑。
 */
public class EndTagChunk extends Chunk<EndTagChunk.H> {

    /**
     * 负责H相关逻辑。
     */
    public class H extends Chunk.NodeHeader {

        /**
         * 初始化H实例。
         */
        public H() {
            super(ChunkType.XmlEndElement);
            this.size = 24;
        }
    }

    public StartTagChunk start;

    /**
     * 初始化EndTagChunk实例。
     */
    public EndTagChunk(Chunk parent, StartTagChunk start) {
        super(parent);
        this.start=start;
    }

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        w.write(stringIndex(null, start.namespace));
        w.write(stringIndex(null, start.name));
    }

}
