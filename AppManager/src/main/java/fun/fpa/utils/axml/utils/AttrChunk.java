package fun.fpa.utils.axml.utils;

import android.text.TextUtils;

import java.io.IOException;

/**
 * 负责AttrChunk相关逻辑。
 */
public class AttrChunk extends Chunk<Chunk.EmptyHeader> {

    private final StartTagChunk startTagChunk;
    public String prefix;
    public String name;
    public String namespace;
    public String rawValue;

    /**
     * 初始化AttrChunk实例。
     */
    public AttrChunk(StartTagChunk startTagChunk) {
        super(startTagChunk);
        this.startTagChunk = startTagChunk;
        header.size=20;
    }

    public ValueChunk value = new ValueChunk(this);

    /**
     * 处理preWrite相关逻辑。
     */
    @Override
    public void preWrite() {
        value.calc();
    }

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        w.write(startTagChunk.stringIndex(null, TextUtils.isEmpty(namespace) ? null : namespace));
        w.write(startTagChunk.stringIndex(namespace,name));
        if (value.type == 0x03)
            w.write(startTagChunk.stringIndex(null,rawValue));
        else
            w.write(-1);
        value.write(w);
    }

}
