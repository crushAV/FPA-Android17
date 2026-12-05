package fun.fpa.utils;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import java.security.MessageDigest;
import java.util.Locale;

/**
 * 应用签名工具类，用于读取当前 APK 的签名证书指纹。
 */
public final class SigningUtils {
    private SigningUtils() {
    }

    /**
     * 获取当前应用签名证书的 SHA-256 十六进制指纹，失败时返回 null。
     */
    public static String getSelfCertSha256(Context context) {
        try {
            PackageManager packageManager = context.getPackageManager();
            PackageInfo packageInfo = packageManager.getPackageInfo(
                    context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            SigningInfo signingInfo = packageInfo.signingInfo;
            if (signingInfo == null) {
                return null;
            }
            Signature[] signers = signingInfo.getApkContentsSigners();
            if (signers == null || signers.length == 0) {
                return null;
            }
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                builder.append(String.format(Locale.US, "%02x", b));
            }
            return builder.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
