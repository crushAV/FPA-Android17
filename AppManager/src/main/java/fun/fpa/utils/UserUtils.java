package fun.fpa.utils;

import android.os.UserHandle;
import android.os.UserManager;
import android.system.Os;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import fun.fpa.FPAApp;

/**
 * UserUtils 工具类，负责通用辅助逻辑。
 */
public class UserUtils {
    /**
     * 负责AndroidUserInfo相关逻辑。
     */
    public static class AndroidUserInfo{
        public String name;
        public int id;
    }
    /**
     * 获取SelfUserId相关信息。
     */
    public static int getSelfUserId(){
        return Os.getuid() / 100000;
    }
    /**
     * 获取AllUserIds相关信息。
     */
    public static HashMap<Integer, String> getAllUserIds(){
        UserManager userManager = FPAApp.appContext.getSystemService(UserManager.class);
        HashMap<Integer, String> maps = new HashMap<>();
        try {
            List<UserHandle> users = userManager.getUserProfiles();

            for (UserHandle user : users) {
                Field f = UserHandle.class.getDeclaredField("mHandle");
                f.setAccessible(true);
                int userId = (Integer) f.get(user);
                maps.put(userId, "");
            }
            return maps;
        } catch (Exception e) {
            maps.put(getSelfUserId(), "");
            return maps;
        }
    }
}
