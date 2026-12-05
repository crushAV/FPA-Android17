package io.github.libxposed.api;

import android.content.pm.ApplicationInfo;

/**
 * Interface for module initialization.
 */
@SuppressWarnings("unused")
public interface XposedModuleInterface {
    /**
     * Wraps information about the process in which the module is loaded.
     */
    interface ModuleLoadedParam {
        /**
         * Gets information about whether the module is running in system server.
         *
         * @return {@code true} if the module is running in system server
         */
        boolean isSystemServer();

        /**
         * Gets the process name.
         *
         * @return The process name
         */
        String getProcessName();
    }

    /**
     * Wraps information about system server.
     */
    interface SystemServerLoadedParam {
        /**
         * Gets the class loader of system server.
         *
         * @return The class loader
         */
        ClassLoader getClassLoader();
    }

    /**
     * Wraps information about the package being loaded.
     */
    interface PackageLoadedParam {
        /**
         * Gets the package name of the package being loaded.
         *
         * @return The package name.
         */
        String getPackageName();

        /**
         * Gets the {@link ApplicationInfo} of the package being loaded.
         *
         * @return The ApplicationInfo.
         */
        ApplicationInfo getApplicationInfo();

        /**
         * Gets default class loader.
         *
         * @return the default class loader
         */
        ClassLoader getDefaultClassLoader();

        /**
         * Gets the class loader of the package being loaded.
         *
         * @return The class loader.
         */
        ClassLoader getClassLoader();

        /**
         * Gets information about whether is this package the first and main package of the app process.
         *
         * @return {@code true} if this is the first package.
         */
        boolean isFirstPackage();
    }

    /**
     * Gets notified when a package is loaded into the app process.<br/>
     * This callback could be invoked multiple times for the same process on each package.
     *
     * @param param Information about the package being loaded
     */
    default void onPackageLoaded(PackageLoadedParam param) {
    }

    /**
     * Gets notified when the system server is loaded.
     *
     * @param param Information about system server
     */
    default void onSystemServerLoaded(SystemServerLoadedParam param) {
    }
}
