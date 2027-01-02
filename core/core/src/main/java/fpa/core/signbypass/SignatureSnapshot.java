package fpa.core.signbypass;

import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 官方签名的一次性不可变快照（版本 1）。
 *
 * 启动读取 config.json 后一次性捕获当前签名与历史签名，并预计算 SHA-256；
 * 之后 PackageInfo.signatures / SigningInfo / InstallSourceInfo / MessageDigest /
 * hasSigningCertificate 等所有输出路径都从这里读取，避免逐次重建时字段不一致。
 */
public final class SignatureSnapshot {
    public static final int VERSION = 1;

    private final Signature[] current;
    private final Signature[] history;
    private final byte[][] der;
    private final byte[][] sha256;
    private final byte[][] sha1;
    private final byte[][] md5;
    private final PublicKey[] publicKeys;
    private final String fingerprint;

    private SignatureSnapshot(Signature[] signatures) {
        int len = signatures == null ? 0 : signatures.length;
        current = new Signature[len];
        history = new Signature[len];
        der = new byte[len][];
        sha256 = new byte[len][];
        sha1 = new byte[len][];
        md5 = new byte[len][];
        publicKeys = new PublicKey[len];
        CertificateFactory certificateFactory = null;
        try {
            certificateFactory = CertificateFactory.getInstance("X.509");
        } catch (Throwable ignored) {
        }
        StringBuilder fp = new StringBuilder();
        for (int i = 0; i < len; i++) {
            byte[] bytes = signatures[i] == null ? new byte[0] : signatures[i].toByteArray();
            der[i] = bytes;
            current[i] = new Signature(bytes);
            history[i] = new Signature(bytes);
            sha256[i] = digest(bytes, "SHA-256");
            sha1[i] = digest(bytes, "SHA-1");
            md5[i] = digest(bytes, "MD5");
            if (certificateFactory != null && bytes.length > 0) {
                try (ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
                    X509Certificate certificate =
                            (X509Certificate) certificateFactory.generateCertificate(in);
                    publicKeys[i] = certificate.getPublicKey();
                } catch (Throwable ignored) {
                }
            }
            if (i > 0) fp.append(':');
            fp.append(toHex(sha256[i]));
        }
        fingerprint = fp.toString();
    }

    public static SignatureSnapshot capture(Signature[] signatures) {
        if (signatures == null || signatures.length == 0) {
            return null;
        }
        return new SignatureSnapshot(signatures);
    }

    public static SignatureSnapshot fromAppEnv() {
        return capture(fpa.hook.AppEnv.signatures);
    }

    public int version() {
        return VERSION;
    }

    public boolean isEmpty() {
        return current.length == 0;
    }

    public int size() {
        return current.length;
    }

    /** 每次返回独立副本，调用方可以安全改写 PackageInfo 字段。 */
    public Signature[] cloneCurrent() {
        return cloneArray(current);
    }

    public Signature[] cloneHistory() {
        return cloneArray(history);
    }

    /** 第一张证书的 DER 字节；不存在时返回 null。 */
    public byte[] firstDer() {
        return der.length == 0 ? null : der[0].clone();
    }

    /** 第一张证书的 SHA-256；不存在时返回 null。 */
    public byte[] firstSha256() {
        return sha256.length == 0 ? null : sha256[0].clone();
    }

    public String fingerprint() {
        return fingerprint;
    }

    public boolean hasSha256(byte[] expected) {
        if (expected == null) {
            return false;
        }
        for (byte[] digest : sha256) {
            if (Arrays.equals(expected, digest)) {
                return true;
            }
        }
        return false;
    }

    /** 严格匹配任一官方证书 DER，供摘要 hook 精确识别输入。 */
    public boolean matchesDer(byte[] input) {
        if (input == null || der.length == 0) {
            return false;
        }
        for (byte[] item : der) {
            if (Arrays.equals(item, input)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 输入正好是官方签名证书 DER 时返回对应摘要算法的官方摘要副本。
     * 支持 SHA-256 / SHA-1 / MD5（去连字符、大小写不敏感匹配算法名）。
     */
    public byte[] matchingDigestForDer(byte[] input, String algorithm) {
        if (input == null || der.length == 0 || algorithm == null) {
            return null;
        }
        for (int i = 0; i < der.length; i++) {
            if (Arrays.equals(der[i], input)) {
                return digestForAlgorithm(i, algorithm);
            }
        }
        return null;
    }

    private byte[] digestForAlgorithm(int index, String algorithm) {
        String normalized = algorithm.toUpperCase(java.util.Locale.ROOT).replace("-", "");
        byte[][] source;
        if ("SHA256".equals(normalized)) {
            source = sha256;
        } else if ("SHA1".equals(normalized)) {
            source = sha1;
        } else if ("MD5".equals(normalized)) {
            source = md5;
        } else {
            return null;
        }
        if (index < 0 || index >= source.length) {
            return null;
        }
        byte[] value = source[index];
        return value == null || value.length == 0 ? null : value.clone();
    }

    /** 用快照重建 SigningInfo，当前与历史保持一致（官方包本身只有单证书）。 */
    public SigningInfo buildSigningInfo(SigningInfo original) {
        try {
            List<Signature> cur = new ArrayList<>();
            Collections.addAll(cur, cloneCurrent());
            List<Signature> hist = new ArrayList<>();
            Collections.addAll(hist, cloneHistory());
            List<PublicKey> keys = new ArrayList<>();
            boolean usedSnapshotKeys = false;
            for (PublicKey key : publicKeys) {
                if (key != null) {
                    keys.add(key);
                    usedSnapshotKeys = true;
                }
            }
            int scheme = SigningInfo.VERSION_SIGNING_BLOCK_V3;
            if (original != null) {
                if (!usedSnapshotKeys) {
                    Collection<PublicKey> originalKeys = original.getPublicKeys();
                    if (originalKeys != null) {
                        keys.addAll(originalKeys);
                    }
                }
                scheme = original.getSchemeVersion();
            }
            return new SigningInfo(scheme, cur, keys, hist);
        } catch (Throwable t) {
            return null;
        }
    }

    public boolean applyTo(PackageInfo packageInfo) {
        if (packageInfo == null) {
            return false;
        }
        packageInfo.signatures = cloneCurrent();
        return true;
    }

    public String describe() {
        return "v" + VERSION + ",count=" + current.length + ",sha256=" + fingerprint;
    }

    private static Signature[] cloneArray(Signature[] source) {
        Signature[] out = new Signature[source.length];
        for (int i = 0; i < source.length; i++) {
            out[i] = new Signature(source[i].toByteArray());
        }
        return out;
    }

    private static byte[] digest(byte[] input, String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm).digest(input);
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    private static String toHex(byte[] data) {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}
