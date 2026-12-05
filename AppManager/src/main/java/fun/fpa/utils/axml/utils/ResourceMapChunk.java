package fun.fpa.utils.axml.utils;

import java.io.IOException;
import java.util.LinkedList;
import java.util.List;

/**
 * 负责ResourceMapChunk相关逻辑。
 */
public class ResourceMapChunk extends Chunk<ResourceMapChunk.H> {

    /**
     * 负责H相关逻辑。
     */
    public class H extends Chunk.Header{

        /**
         * 初始化H实例。
         */
        public H() {
            super(ChunkType.XmlResourceMap);
        }

        /**
         * 写入Ex相关内容。
         */
        @Override
        public void writeEx(IntWriter w) throws IOException {

        }
    }

    /**
     * 初始化ResourceMapChunk实例。
     */
    public ResourceMapChunk(Chunk parent) {
        super(parent);
    }

    private LinkedList<Integer> ids;

    /**
     * 处理preWrite相关逻辑。
     */
    @Override
    public void preWrite() {
        List<StringPoolChunk.RawString> rss=stringPool().rawStrings;
        ids= new LinkedList<>();
        for (StringPoolChunk.RawString r:rss){
            if (r.origin.id>=0) {
                ids.add(r.origin.id);
            } else {
                break;
            }
        }
        header.size=ids.size()*4+header.headerSize;
    }

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        for (int i:ids) w.write(i);
    }

}
