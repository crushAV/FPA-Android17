package fun.fpa.utils.axml.utils;

import android.content.Context;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

/**
 * 负责Chunk相关逻辑。
 */
public abstract class Chunk<H extends Chunk.Header> {

    private boolean isCalculated = false;
    protected Context context;
    private final Chunk parent;
    public H header;

    /**
     * 负责Header相关逻辑。
     */
    public abstract static class Header {
        short type;
        short headerSize;
        int size;

        /**
         * 初始化Header实例。
         */
        public Header(ChunkType ct){
            type=ct.type;
            headerSize=ct.headerSize;
        }

        /**
         * 处理write相关逻辑。
         */
        public void write(IntWriter w) throws IOException {
            w.write(type);
            w.write(headerSize);
            w.write(size);
            writeEx(w);
        }

        /**
         * 写入Ex相关内容。
         */
        public abstract void writeEx(IntWriter w) throws IOException;
    }

    /**
     * 负责NodeHeader相关逻辑。
     */
    public abstract static class NodeHeader extends Header{

        public int lineNo=1;
        public int comment=-1;

        /**
         * 初始化NodeHeader实例。
         */
        public NodeHeader(ChunkType ct) {
            super(ct);
            headerSize=0x10;
        }

        /**
         * 处理write相关逻辑。
         */
        @Override
        public void write(IntWriter w) throws IOException {
            w.write(type);
            w.write(headerSize);
            w.write(size);
            w.write(lineNo);
            w.write(comment);
            writeEx(w);
        }

        /**
         * 写入Ex相关内容。
         */
        @Override
        public void writeEx(IntWriter w) throws IOException {
        }
    }

    /**
     * 负责EmptyHeader相关逻辑。
     */
    public class EmptyHeader extends Header {
        /**
         * 初始化EmptyHeader实例。
         */
        public EmptyHeader() {
            super(ChunkType.Null);
        }
        /**
         * 写入Ex相关内容。
         */
        @Override
        public void writeEx(IntWriter w) throws IOException {
        }
        /**
         * 处理write相关逻辑。
         */
        @Override
        public void write(IntWriter w) throws IOException {
        }
    }

    /**
     * 初始化Chunk实例。
     */
    public Chunk(Chunk parent) {
        this.parent = parent;
        try {
            Class<H> t = (Class<H>)((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[0];
            Constructor[] cs=t.getConstructors();
            for (Constructor c:cs) {
                Type[] ts=c.getParameterTypes();
                if (ts.length==1&&Chunk.class.isAssignableFrom((Class<?>)ts[0]))
                    header = (H) c.newInstance(this);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 处理write相关逻辑。
     */
    public void write(IntWriter w) throws IOException {
        int pos=w.getPos();
        calc();
        header.write(w);
        writeEx(w);
        assert w.getPos()-pos==header.size:(w.getPos()-pos)+" instead of "+header.size+" bytes were written:"+getClass().getName();
    }

    /**
     * 获取Parent相关信息。
     */
    public Chunk getParent() {
        return parent;
    }

    /**
     * 获取Context相关信息。
     */
    public Context getContext() {
        if (context!=null) return context;
        return getParent().getContext();
    }

    /**
     * 处理calc相关逻辑。
     */
    public int calc() {
        if (!isCalculated){
            preWrite();
            isCalculated=true;
        }
        return header.size;
    }

    /**
     * 处理root相关逻辑。
     */
    public XmlChunk root() {
        return getParent().root();
    }

    /**
     * 处理stringIndex相关逻辑。
     */
    public int stringIndex(String namespace, String s) {
        return stringPool().stringIndex(namespace, s);
    }

    /**
     * 处理stringPool相关逻辑。
     */
    public StringPoolChunk stringPool() {
        return root().stringPool;
    }

    /**
     * 获取ReferenceResolver相关信息。
     */
    public ReferenceResolver getReferenceResolver() {
        return root().getReferenceResolver();
    }

    /**
     * 处理preWrite相关逻辑。
     */
    public void preWrite() {}
    /**
     * 写入Ex相关内容。
     */
    public abstract void writeEx(IntWriter w) throws IOException;

}
