package fun.fpa.utils.axml.utils;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 负责IntWriter相关逻辑。
 */
public class IntWriter {

    private final OutputStream os;
    private final boolean bigEndian = false;
    private int pos=0;

    /**
     * 初始化IntWriter实例。
     */
    public IntWriter(OutputStream os){
        this.os=os;
    }

    /**
     * 处理write相关逻辑。
     */
    public void write(byte b) throws IOException {
        os.write(b);
        pos+=1;
    }

    /**
     * 处理write相关逻辑。
     */
    public void write(short s) throws IOException {
        if (!bigEndian){
            os.write(s&0xff);
            os.write((s>>>8)&0xff);
        }else{
            os.write((s>>>8)&0xff);
            os.write(s&0xff);
        }
        pos+=2;
    }

    /**
     * 处理write相关逻辑。
     */
    public void write(char x) throws IOException {
        write((short)x);
    }

    /**
     * 处理write相关逻辑。
     */
    public void write(int x) throws IOException {
        if (!bigEndian){
            os.write(x&0xff);
            x>>>=8;
            os.write(x&0xff);
            x>>>=8;
            os.write(x&0xff);
            x>>>=8;
            os.write(x&0xff);
        }else{
            throw new RuntimeException();
        }
        pos+=4;
    }

    /**
     * 处理close相关逻辑。
     */
    public void close() throws IOException {
        os.close();
    }

    /**
     * 获取Pos相关信息。
     */
    public int getPos() {
        return pos;
    }

}
