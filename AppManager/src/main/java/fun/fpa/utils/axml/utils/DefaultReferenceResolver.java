package fun.fpa.utils.axml.utils;

import android.annotation.SuppressLint;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import fun.fpa.utils.axml.AXMLEncoder;

/**
 * 负责DefaultReferenceResolver相关逻辑。
 */
public class DefaultReferenceResolver implements ReferenceResolver {

    static Pattern pat = Pattern.compile("^@\\+?(?:(\\w+):)?(?:(\\w+)/)?(\\w+)$");

    /**
     * 处理resolve相关逻辑。
     */
    public int resolve(ValueChunk value, String ref) {
        Matcher m = pat.matcher(ref);
        if (!m.matches()) throw new RuntimeException("invalid reference");
        String pkg = m.group(1);
        String type = m.group(2);
        String name = m.group(3);

        try {
            return Integer.parseInt(Objects.requireNonNull(name), AXMLEncoder.Config.defaultReferenceRadix);
        } catch (Exception e) {
            e.printStackTrace();
        }

        @SuppressLint("DiscouragedApi")
        int id = value.getContext().getResources().getIdentifier(name,type,pkg);
        return id;
    }

}
