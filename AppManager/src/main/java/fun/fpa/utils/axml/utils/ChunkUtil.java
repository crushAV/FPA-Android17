package fun.fpa.utils.axml.utils;

import java.io.IOException;

/**
 * 负责ChunkUtil相关逻辑。
 */
class ChunkUtil {

	/**
	 * 读取CheckType相关内容。
	 */
	public static void readCheckType(IntReader reader, int expectedType) throws IOException {
		int type = reader.readInt();
		if (type != expectedType) {
			throw new IOException(
					"Expected chunk of type 0x" + Integer.toHexString(expectedType) +
							", read 0x" + Integer.toHexString(type) + ".");
		}
	}

}
