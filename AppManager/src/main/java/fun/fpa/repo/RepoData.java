package fun.fpa.repo;

import java.util.ArrayList;
import java.util.List;

import fun.fpa.provider.IAppInfoProvider;

/**
 * 负责RepoData相关逻辑。
 */
public class RepoData {
    /**
     * 负责ModuleInfo相关逻辑。
     */
    public static class ModuleInfo {
        public String pkg;
        public String author;
        public String readme_text;
        public String readme_html;
        public String summary;
        public String desc;

        public long version_time;
        public long new_version_time;
        public String new_version_name;
        public long new_version_code;
        public int xplspmax;
        public int xplegacymax;

        public List<String> avail_apps = new ArrayList<>();
        public List<String> full_avail_apps = new ArrayList<>();
    }

    /**
     * 负责LocalRepoAppData相关逻辑。
     */
    public static class LocalRepoAppData {
        public IAppInfoProvider.AppInfo appInfo;
        public List<ModuleInfo> modules = new ArrayList<>();
    }
}
