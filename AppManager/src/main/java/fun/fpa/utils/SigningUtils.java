package fun.fpa.utils;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.UnrecoverableKeyException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * 应用签名工具类：读取当前 APK 的签名证书指纹，以及加载/校验用户导入的密钥库。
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

    /**
     * 按 JKS → PKCS12 → BKS 依次尝试加载签名密钥库，兼容用户导入的各种格式与内置的 PKCS12。
     */
    public static KeyStore loadKeyStore(String path, String storePassword) throws Exception {
        Exception last = null;
        for (String type : new String[]{"JKS", "PKCS12", "BKS"}) {
            try {
                KeyStore keyStore = KeyStore.getInstance(type);
                try (InputStream in = new FileInputStream(path)) {
                    keyStore.load(in, storePassword == null ? new char[0] : storePassword.toCharArray());
                }
                return keyStore;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("Unsupported keystore");
    }

    /**
     * 从内存字节加载密钥库（用于导入新签名时的即时校验）。
     */
    public static KeyStore loadKeyStore(byte[] data, String storePassword) throws Exception {
        Exception last = null;
        for (String type : new String[]{"JKS", "PKCS12", "BKS"}) {
            try {
                KeyStore keyStore = KeyStore.getInstance(type);
                try (InputStream in = new ByteArrayInputStream(data)) {
                    keyStore.load(in, storePassword == null ? new char[0] : storePassword.toCharArray());
                }
                return keyStore;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("Unsupported keystore");
    }

    /**
     * 校验密钥库（文件路径）。
     */
    public static String validateKeyStore(String path, String storePassword, String alias, String aliasKey) {
        KeyStore keyStore;
        try {
            keyStore = loadKeyStore(path, storePassword);
        } catch (Exception e) {
            return "store_invalid";
        }
        return validateLoadedKeyStore(keyStore, alias, aliasKey);
    }

    /**
     * 校验密钥库（内存字节，用于导入前校验）。
     */
    public static String validateKeyStore(byte[] data, String storePassword, String alias, String aliasKey) {
        KeyStore keyStore;
        try {
            keyStore = loadKeyStore(data, storePassword);
        } catch (Exception e) {
            return "store_invalid";
        }
        return validateLoadedKeyStore(keyStore, alias, aliasKey);
    }


    /**
     * 读取密钥库内可用的私钥别名列表（按字典序排列）。
     */
    public static List<String> listAliases(String path, String storePassword) throws Exception {
        return collectAliases(loadKeyStore(path, storePassword));
    }

    /**
     * 从内存字节读取密钥库内可用的私钥别名列表（按字典序排列）。
     */
    public static List<String> listAliases(byte[] data, String storePassword) throws Exception {
        return collectAliases(loadKeyStore(data, storePassword));
    }

    private static List<String> collectAliases(KeyStore keyStore) throws Exception {
        List<String> aliases = new ArrayList<>();
        Enumeration<String> enumeration = keyStore.aliases();
        while (enumeration.hasMoreElements()) {
            String alias = enumeration.nextElement();
            try {
                if (keyStore.isKeyEntry(alias)) {
                    aliases.add(alias);
                }
            } catch (Exception ignored) {
            }
        }
        Collections.sort(aliases, String.CASE_INSENSITIVE_ORDER);
        return aliases;
    }

    private static String validateLoadedKeyStore(KeyStore keyStore, String alias, String aliasKey) {
        try {
            if (!keyStore.containsAlias(alias)) {
                return "alias_missing";
            }
            KeyStore.Entry entry;
            try {
                entry = keyStore.getEntry(alias, new KeyStore.PasswordProtection(
                        aliasKey == null ? new char[0] : aliasKey.toCharArray()));
            } catch (UnrecoverableKeyException e) {
                return "alias_key_invalid";
            } catch (Exception e) {
                return "alias_key_invalid";
            }
            if (!(entry instanceof KeyStore.PrivateKeyEntry)) {
                return "alias_missing";
            }
            KeyStore.PrivateKeyEntry privateKeyEntry = (KeyStore.PrivateKeyEntry) entry;
            if (privateKeyEntry.getPrivateKey() == null || privateKeyEntry.getCertificate() == null) {
                return "alias_missing";
            }
            return null;
        } catch (Exception e) {
            return "store_invalid";
        }
    }
}
