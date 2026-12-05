package fun.fpa.utils.axml.utils;

import android.content.Context;

import java.io.IOException;

/**
 * 负责XmlChunk相关逻辑。
 */
public class XmlChunk extends Chunk<XmlChunk.H> {

    private final ResourceMapChunk resourceMap = new ResourceMapChunk(this);
    StringPoolChunk stringPool = new StringPoolChunk(this);
    TagChunk content;

    /**
     * 初始化XmlChunk实例。
     */
    public XmlChunk(Context context) {
        super(null);
        this.context=context;
    }

    /**
     * 负责H相关逻辑。
     */
    public class H extends Chunk.Header {

        /**
         * 初始化H实例。
         */
        public H() {
            super(ChunkType.Xml);
        }

        /**
         * 写入Ex相关内容。
         */
        @Override
        public void writeEx(IntWriter w) throws IOException {

        }
    }

    /**
     * 处理preWrite相关逻辑。
     */
    @Override
    public void preWrite() {
        header.size=header.headerSize + content.calc()+stringPool.calc() + resourceMap.calc();
    }

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        stringPool.write(w);
        resourceMap.write(w);
        content.write(w);
    }

    /**
     * 处理root相关逻辑。
     */
    @Override
    public XmlChunk root() {
        return this;
    }

    private ReferenceResolver referenceResolver;
    /**
     * 获取ReferenceResolver相关信息。
     */
    @Override
    public ReferenceResolver getReferenceResolver() {
        if (referenceResolver == null) referenceResolver= new DefaultReferenceResolver();
        return referenceResolver;
    }

}
