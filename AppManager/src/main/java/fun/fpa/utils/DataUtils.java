
package fun.fpa.utils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.DecimalFormat;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * DataUtils 工具类，负责通用辅助逻辑。
 */
public class DataUtils {
    /**
     * 处理objectToBytes相关逻辑。
     */
    public static byte[] objectToBytes(Object object){
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ObjectOutputStream objectOutputStream =  new ObjectOutputStream(out);
            objectOutputStream.writeObject(object);
            objectOutputStream.close();
            byte[] v = out.toByteArray();
            return gzipCompress(v);
        } catch (IOException e) {
            return new byte[0];
        }
    }
    /**
     * 处理deflateCompress相关逻辑。
     */
    public static byte[] deflateCompress(byte[] b){
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            Deflater deflater = new Deflater();
            DeflaterOutputStream gzip = new DeflaterOutputStream(out, deflater);
            gzip.write(b);
            gzip.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return out.toByteArray();
    }
    /**
     * 处理deflateUncompress相关逻辑。
     */
    public static byte[] deflateUncompress(byte[] b){
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            Inflater inflater = new Inflater();
            InflaterOutputStream gzip = new InflaterOutputStream(out, inflater);
            gzip.write(b);
            gzip.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return out.toByteArray();
    }
    /**
     * 处理bytesToObject相关逻辑。
     */
    public static Object bytesToObject(byte[] bs){
        try {
            return new ObjectInputStream(new ByteArrayInputStream(gzipUncompress(bs))).readObject();
        } catch (Exception e) {
            return null;
        }
    }
    /**
     * 读取AllBytes相关内容。
     */
    public static byte[] readAllBytes(InputStream inp) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = inp.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }
    /**
     * 处理convertBytesFix相关逻辑。
     */
    public static String convertBytesFix(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }

        int exp = (int) (Math.log(bytes) / Math.log(1024));
        char unit = "KMGTPE".charAt(exp - 1);
        double convertedValue = bytes / Math.pow(1024, exp);

        DecimalFormat df = new DecimalFormat("0.00");
        String formattedValue = df.format(convertedValue);

        return formattedValue +  unit + "B";
    }
    /**
     * 处理decryptByAES_CBC相关逻辑。
     */
    public static String decryptByAES_CBC(byte[] data, byte[] key, byte[] Iv) {
        try {
            SecretKeySpec secretKeySpec = new SecretKeySpec(key, "AES");
            IvParameterSpec ivParameterSpec = new IvParameterSpec(Iv);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, secretKeySpec,ivParameterSpec);
            byte[] decryptedData = cipher.doFinal(data);
            return new String(decryptedData, StandardCharsets.UTF_8);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 处理hexToByteArray相关逻辑。
     */
    public static byte[] hexToByteArray(String inHex) {
        int hexlen = inHex.length();
        byte[] result;
        if (hexlen % 2 == 1) {
            //奇数
            hexlen++;
            result = new byte[(hexlen / 2)];
            inHex = "0" + inHex;
        } else {
            //偶数
            result = new byte[(hexlen / 2)];
        }
        int j = 0;
        for (int i = 0; i < hexlen; i += 2) {
            result[j] = (byte) Integer.parseInt(inHex.substring(i, i + 2), 16);
            j++;
        }
        return result;
    }
    /**
     * 获取FileSha1相关信息。
     */
    public static String getFileSha1(File f){
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            FileInputStream in = new FileInputStream(f);
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
            in.close();
            byte[] hash = digest.digest();
            return byteArrayToHex(hash);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 复制Stream相关内容。
     */
    public static void copyStream(InputStream ins, OutputStream out){
        try {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = ins.read(buffer)) != -1) out.write(buffer, 0, read);
        } catch (java.io.IOException e) {
            // 不能静默吞异常：调用方（拷贝 apk / 解包 apks / 导出签名）会误以为写成功，
            // 留下截断文件且后续失败点难以定位。
            throw new RuntimeException("stream copy failed", e);
        }
    }
    /**
     * 处理hexDec相关逻辑。
     */
    public static String hexDec(String hex){
        try {
            byte[] bytes = hexToByteArray(hex);
            return new String(bytes);
        }catch (Exception e){
            return "";
        }

    }
    /**
     * 处理hexEnc相关逻辑。
     */
    public static String hexEnc(String str) {
        byte[] bytes = str.getBytes();
        return byteArrayToHex(bytes);
    }
    /**
     * 处理byteArrayToHex相关逻辑。
     */
    public static String byteArrayToHex(byte[] bytes) {
        StringBuffer sb = new StringBuffer();
        for (int i = 0; i < bytes.length; i++) {
            String hex = Integer.toHexString(bytes[i] & 0xFF).toUpperCase();
            if (hex.length() < 2) {
                sb.append(0);
            }
            sb.append(hex);
        }
        return sb.toString();
    }
    /**
     * 处理convertBytesToString相关逻辑。
     */
    public static String convertBytesToString(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }

        int exp = (int) (Math.log(bytes) / Math.log(1024));
        char unit = "KMGTPE".charAt(exp - 1);
        double convertedValue = bytes / Math.pow(1024, exp);

        DecimalFormat df = new DecimalFormat("#.##");
        String formattedValue = df.format(convertedValue);

        return formattedValue + " " + unit + "B";
    }
    /**
     * 获取DataMD5相关信息。
     */
    public static String getDataMD5(byte[] data){
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            digest.update(data);
            return byteArrayToHex(digest.digest());
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 获取FileMD5相关信息。
     */
    public static String getFileMD5(File file) {
        try {
            if (!file.isFile()) {
                return null;
            }

            MessageDigest digest = MessageDigest.getInstance("MD5");
            FileInputStream in = new FileInputStream(file);
            byte[] buffer = new byte[1024];
            int len;
            while ((len = in.read(buffer, 0, 1024)) != -1) {
                digest.update(buffer, 0, len);
            }
            in.close();
            return byteArrayToHex(digest.digest());
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 获取StrMD5相关信息。
     */
    public static String getStrMD5(String data){
        return getDataMD5(data.getBytes(StandardCharsets.UTF_8));
    }
    /**
     * 获取StrSha1相关信息。
     */
    public static String getStrSha1(String data){
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(data.getBytes(StandardCharsets.UTF_8));
            return byteArrayToHex(digest.digest());
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 处理decryptByAES_ECB相关逻辑。
     */
    public static byte[] decryptByAES_ECB(byte[] data, String key) {
        try {
            SecretKeySpec secretKeySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES");
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, secretKeySpec);
            return cipher.doFinal(data);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 处理encryptByAES_ECB相关逻辑。
     */
    public static byte[] encryptByAES_ECB(byte[] data, String key) {
        try {
            SecretKeySpec secretKeySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES");
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKeySpec);
            return cipher.doFinal(data);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    /**
     * 处理convertMillisecondsToTime相关逻辑。
     */
    public static String convertMillisecondsToTime(long milliseconds) {
        long minutes = (milliseconds / 1000) / 60;
        long seconds = (milliseconds / 1000) % 60;
        long remainingMilliseconds = milliseconds % 1000;

        return String.format("%02d:%02d.%03d", minutes, seconds, remainingMilliseconds);
    }
    /**
     * 处理convertSecondToString相关逻辑。
     */
    public static String convertSecondToString(long milliseconds) {
        StringBuilder sb = new StringBuilder();
        long days = milliseconds / 86400;
        long hours = (milliseconds % 86400) / 3600;
        long minutes = (milliseconds % 3600) / 60;
        long seconds = milliseconds % 60;

        if (days > 0) {
            sb.append(days).append("天");
        }
        if (hours > 0) {
            sb.append(hours).append("小时");
        }
        if (minutes > 0) {
            sb.append(minutes).append("分钟");
        }
        if (seconds > 0) {
            sb.append(seconds).append("秒");
        }
        return sb.toString();
    }
    /**
     * 处理gzipCompress相关逻辑。
     */
    public static byte[] gzipCompress(byte[] b){
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            java.util.zip.GZIPOutputStream gzip = new java.util.zip.GZIPOutputStream(out);
            gzip.write(b);
            gzip.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return out.toByteArray();
    }
    /**
     * 处理gzipUncompress相关逻辑。
     */
    public static byte[] gzipUncompress(byte[] b){
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            java.util.zip.GZIPInputStream gzip = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(b));
            byte[] buffer = new byte[4096];
            int read;
            while ((read = gzip.read(buffer)) != -1) out.write(buffer, 0, read);
            gzip.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return out.toByteArray();
    }
}
