package fun.fpa.repo;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/**
 * 仓库下载路径与校验字段的纯 Java 策略，供界面与单元测试共用。
 */
public final class RepoIntegrityPolicy {
    private static final String[] ALLOWED_BASES = {
            "https://repo.fpfast.top/repo/file/",
            "https://repoact.dtproj.top/repo/file/"
    };

    private RepoIntegrityPolicy() {
    }

    /** 拒绝空值、路径分隔符、控制字符与 ".." 等可能逃逸仓库路径的片段。 */
    public static boolean isSafeSegment(String value) {
        if (value == null || value.isEmpty() || value.length() > 200) {
            return false;
        }
        if (".".equals(value) || "..".equals(value) || value.contains("..")) {
            return false;
        }
        if (value.indexOf('/') >= 0 || value.indexOf('\\') >= 0) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return false;
            }
        }
        return true;
    }

    /** 固定 HTTPS 仓库基址，三个路径片段均做安全校验与 URL 编码。 */
    public static String buildFileUrl(String baseUrl, String pkg, String tag, String fileName) {
        boolean allowedBase = false;
        if (baseUrl != null) {
            for (String candidate : ALLOWED_BASES) {
                if (candidate.equals(baseUrl)) {
                    allowedBase = true;
                    break;
                }
            }
        }
        if (!allowedBase) {
            throw new IllegalArgumentException("Invalid repository base URL");
        }
        if (!isSafeSegment(pkg) || !isSafeSegment(tag) || !isSafeSegment(fileName)) {
            throw new IllegalArgumentException("Invalid repository file path");
        }
        return baseUrl + encodeSegment(pkg) + "/" + encodeSegment(tag) + "/" + encodeSegment(fileName);
    }

    /** 校验服务端可选提供的 SHA-256 十六进制字符串。 */
    public static boolean isValidSha256(String value) {
        if (value == null || value.length() != 64) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static String encodeSegment(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
