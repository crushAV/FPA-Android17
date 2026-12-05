package fun.fpa.utils.axml.utils;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.os.Build;
import android.text.TextUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;

import fun.fpa.utils.axml.AXMLEncoder;

/**
 * 负责StringPoolChunk相关逻辑。
 */
public class StringPoolChunk extends Chunk<StringPoolChunk.H> {

    ArrayList<RawString> rawStrings;
    int[] stylesOffset;
    /**
     * 定义Encoding相关枚举值。
     */
    public enum Encoding {
        UNICODE,
        UTF8
    }
    private int[] stringsOffset;

    Encoding encoding = AXMLEncoder.Config.encoding;

    /**
     * 初始化StringPoolChunk实例。
     */
    public StringPoolChunk(Chunk parent) {
        super(parent);
    }

    /**
     * 负责H相关逻辑。
     */
    public class H extends Chunk.Header {
        public int stringCount;
        public int styleCount;
        public int flags;
        public int stringPoolOffset;
        public int stylePoolOffset;

        /**
         * 初始化H实例。
         */
        public H() {
            super(ChunkType.StringPool);
        }

        /**
         * 写入Ex相关内容。
         */
        @Override
        public void writeEx(IntWriter w) throws IOException {
            w.write(stringCount);
            w.write(styleCount);
            w.write(flags);
            w.write(stringPoolOffset);
            w.write(stylePoolOffset);
        }
    }

    /**
     * 负责RawString相关逻辑。
     */
    public static class RawString {

        StringItem origin;
        char[] cdata;
        byte[] bdata;

        /**
         * 处理length相关逻辑。
         */
        int length() {
            if (cdata != null) return cdata.length;
            return origin.string.length();
        }

        /**
         * 处理padding相关逻辑。
         */
        int padding() {
            if (cdata != null) {
                return (cdata.length*2+4)&2;
            }else{
                return 0;
            }
        }

        /**
         * 处理size相关逻辑。
         */
        int size() {
            if (cdata != null) {
                return cdata.length*2+4+padding();
            }else{
                return bdata.length+3+padding();
            }
        }

        /**
         * 处理write相关逻辑。
         */
        void write(IntWriter w) throws IOException {
            int pos = w.getPos();
            if (cdata != null) {
                w.write((short)length());
                for (char c:cdata) w.write(c);
                w.write((short)0);
                if (padding() == 2)w.write((short)0);
            } else {
                w.write((byte)length());
                w.write((byte)bdata.length);
                for (byte c:bdata) w.write(c);
                w.write((byte)0);
                int p = padding();
                for (int i=0; i<p; ++i) w.write((byte)0);
            }
            assert size() == w.getPos()-pos:size()+","+(w.getPos()-pos);
        }
    }

    /**
     * 处理preWrite相关逻辑。
     */
    @TargetApi(Build.VERSION_CODES.KITKAT)
    @Override
    public void preWrite() {
        rawStrings = new ArrayList<>();
        LinkedList<Integer> offsets= new LinkedList<>();
        int off=0;
        int i=0;
        if (encoding == Encoding.UNICODE) {
            for (LinkedList<StringItem> ss: map.values()) {
                for (StringItem s:ss) {
                    RawString r = new RawString();
                    r.cdata = s.string.toCharArray();
                    r.origin = s;
                    rawStrings.add(r);
                }
            }
        } else {
            for (LinkedList<StringItem> ss: map.values()) {
                for (StringItem s:ss) {
                    RawString r = new RawString();
                    r.bdata = s.string.getBytes(StandardCharsets.UTF_8);
                    r.origin = s;
                    rawStrings.add(r);
                }
            }

        }
        Collections.sort(rawStrings, (lhs, rhs) -> {
            int l = lhs.origin.id;
            int r = rhs.origin.id;
            if (l == -1) l = Integer.MAX_VALUE;
            if (r == -1) r = Integer.MAX_VALUE;
            return l - r;
        });
        for (RawString r:rawStrings) {
            offsets.add(off);
            off += r.size();
        }
        header.stringCount = rawStrings.size();
        header.styleCount = 0;
        header.size = off+header.headerSize+header.stringCount*4+header.styleCount*4;
        header.stringPoolOffset = offsets.size()*4+header.headerSize;
        header.stylePoolOffset = 0;
        stringsOffset = new int[offsets.size()];
        if (encoding == Encoding.UTF8) header.flags |= 0x100;
        for (int x:offsets) stringsOffset[i++] = x;
        stylesOffset = new int[0];
    }

    /**
     * 写入Ex相关内容。
     */
    @Override
    public void writeEx(IntWriter w) throws IOException {
        for (int i:stringsOffset) w.write(i);
        for (int i:stylesOffset) w.write(i);
        for (RawString r:rawStrings) r.write(w);
    }

    /**
     * 负责StringItem相关逻辑。
     */
    public class StringItem {
        public String namespace;
        public String string;
        public int id =- 1;

        /**
         * 初始化StringItem实例。
         */
        public StringItem(String s) {
            string = s;
            namespace = null;
        }

        /**
         * 初始化StringItem实例。
         */
        public StringItem(String namespace,String s) {
            string = s;
            this.namespace=namespace;
            genId();
        }

        /**
         * 设置Namespace相关状态。
         */
        public void setNamespace(String namespace) {
            this.namespace = namespace;
            genId();
        }

        /**
         * 处理genId相关逻辑。
         */
        @SuppressLint("DiscouragedApi")
        public void genId() {
            if (namespace == null) return;
            String pkg="http://schemas.android.com/apk/res-auto".equals(namespace)?getContext().getPackageName():
                    namespace.startsWith("http://schemas.android.com/apk/res/")?namespace.substring("http://schemas.android.com/apk/res/".length()):null;
            if (pkg == null) return;
            id = getContext().getResources().getIdentifier(string,"attr", pkg);
        }
    }

    private final HashMap<String,LinkedList<StringItem>> map = new HashMap<>();
    /**
     * 处理preHandleString相关逻辑。
     */
    private String preHandleString(String s) {
        return s;
    }
    /**
     * 处理addString相关逻辑。
     */
    public void addString(String s) {
        s = preHandleString(s);
        LinkedList<StringItem> list = map.get(s);
        if (list == null) map.put(s, list= new LinkedList<>());
        if (!list.isEmpty()) return;
        StringItem item = new StringItem(s);
        list.add(item);
    }

    /**
     * 处理addString相关逻辑。
     */
    public void addString(String namespace, String s) {
        namespace = preHandleString(namespace);
        s = preHandleString(s);
        LinkedList<StringItem> list = map.get(s);
        if (list == null) map.put(s, list = new LinkedList<>());
        for (StringItem e:list) if (e.namespace == null||e.namespace.equals(namespace)) {
            e.setNamespace(namespace);
            return;
        }
        StringItem item = new StringItem(namespace,s);
        list.add(item);
    }

    /**
     * 处理stringIndex相关逻辑。
     */
    @Override
    public int stringIndex(String namespace, String s) {
        namespace = preHandleString(namespace);
        s = preHandleString(s);
        if (s == null) return -1;
        int l=rawStrings.size();
        for (int i=0; i<l; ++i) {
            StringItem item = rawStrings.get(i).origin;
            if (s.equals(item.string)&&(TextUtils.isEmpty(namespace)||namespace.equals(item.namespace))) return i;
        }
        if (TextUtils.isEmpty(s)) return -1;
        throw new RuntimeException("String: '"+s+"' not found");
    }

}
