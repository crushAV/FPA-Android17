package fpa.core.signbypass;

import org.lsposed.hidden.HiddenApiBypass;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;

import fpa.core.NativeCalls;
import fpa.hook.FPAHook;

/**
 * 解析 IPackageManager$Stub 的 TRANSACTION_* 常量。
 *
 * Android 17 上这些字段不是 public，直接 Field.get 会抛 IllegalAccessException；
 * 部分 ROM 还会叠加 hidden API 限制。这里依次尝试常规反射、HiddenApiBypass、
 * native JNI 读取，避免 strong / GOTBinder 的 binder 分类器因为 code=-1 静默失效。
 */
final class PackageTransactionCodes {

    private static final String TAG = "FPATxCodes";
    private static final String STUB_CLASS = "android.content.pm.IPackageManager$Stub";

    final int getPackageInfo;
    final int getPackageInfoVersioned;
    final int hasSigningCertificate;
    final int hasUidSigningCertificate;
    final int checkSignatures;
    final int checkUidSignatures;

    private PackageTransactionCodes(int getPackageInfo, int getPackageInfoVersioned,
                                    int hasSigningCertificate, int hasUidSigningCertificate,
                                    int checkSignatures, int checkUidSignatures) {
        this.getPackageInfo = getPackageInfo;
        this.getPackageInfoVersioned = getPackageInfoVersioned;
        this.hasSigningCertificate = hasSigningCertificate;
        this.hasUidSigningCertificate = hasUidSigningCertificate;
        this.checkSignatures = checkSignatures;
        this.checkUidSignatures = checkUidSignatures;
    }

    static PackageTransactionCodes resolve() {
        return new PackageTransactionCodes(
                read("TRANSACTION_getPackageInfo"),
                read("TRANSACTION_getPackageInfoVersioned"),
                read("TRANSACTION_hasSigningCertificate"),
                read("TRANSACTION_hasUidSigningCertificate"),
                read("TRANSACTION_checkSignatures"),
                read("TRANSACTION_checkUidSignatures"));
    }

    boolean allResolved() {
        return getPackageInfo > 0
                && getPackageInfoVersioned > 0
                && hasSigningCertificate > 0
                && hasUidSigningCertificate > 0
                && checkSignatures > 0
                && checkUidSignatures > 0;
    }

    String describe() {
        return "getInfo=" + getPackageInfo
                + " getInfoVersioned=" + getPackageInfoVersioned
                + " hasCert=" + hasSigningCertificate
                + " hasUidCert=" + hasUidSigningCertificate
                + " checkSigs=" + checkSignatures
                + " checkUidSigs=" + checkUidSignatures;
    }

    private static int read(String fieldName) {
        Class<?> stub = null;
        try {
            stub = Class.forName(STUB_CLASS);
        } catch (Throwable t) {
            FPAHook.log0(TAG, "load " + STUB_CLASS + " failed: " + t);
            return -1;
        }

        Throwable firstError = null;
        try {
            Field field = stub.getDeclaredField(fieldName);
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == int.class) {
                field.setAccessible(true);
                int value = field.getInt(null);
                if (value > 0) {
                    return value;
                }
            }
        } catch (Throwable t) {
            firstError = t;
        }

        // Android 17 的 IPackageManager$Stub 字段既非 public 又可能被 hidden API 过滤，
        // HiddenApiBypass 直接遍历 ART 的 static fields，不经过 Class.getDeclaredFields 检查。
        try {
            List<Field> fields = HiddenApiBypass.getStaticFields(stub);
            for (Field field : fields) {
                if (fieldName.equals(field.getName()) && field.getType() == int.class) {
                    field.setAccessible(true);
                    int value = field.getInt(null);
                    if (value > 0) {
                        return value;
                    }
                }
            }
        } catch (Throwable t) {
            if (firstError == null) {
                firstError = t;
            }
        }

        // 最后交给 native JNI 兜底；失败时保留 -1，让上层明确记录 degraded。
        try {
            int value = NativeCalls.read_pm_transaction_code(fieldName);
            if (value > 0) {
                return value;
            }
        } catch (Throwable t) {
            if (firstError == null) {
                firstError = t;
            }
        }

        FPAHook.log0(TAG, "read " + fieldName + " failed: " + firstError);
        return -1;
    }
}
