package fpa.bridge;

import android.content.res.AssetManager;

public class FUtils {
    public static int AssetManager_addAssetPath(AssetManager am, String path) {
        return am.addAssetPath(path);
    }
}
