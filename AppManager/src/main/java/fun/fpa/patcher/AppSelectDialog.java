package fun.fpa.patcher;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import fun.fpa.R;
import fun.fpa.databinding.ApplistItemBinding;
import fun.fpa.databinding.ApplistRootBinding;
import fun.fpa.provider.IAppInfoProvider;

/**
 * AppSelectDialog 对话框，负责相关配置或提示交互。
 */
@SuppressLint("ResourceType")
public class AppSelectDialog {


    /**
     * 创建AppSelectDialog相关内容。
     */
    public static void createAppSelectDialog(Context context){
        var mDialog = new AppSelectDialog();
        mDialog.mContext = context;
        mDialog.provider = IAppInfoProvider.checkAndGetProvider(context);
        mDialog.show();
    }

    private Context mContext;
    private List<IAppInfoProvider.AppInfo> appList = new ArrayList<>();
    private List<IAppInfoProvider.AppInfo> clone_appList = new ArrayList<>();
    private IAppInfoProvider provider;
    /**
     * 初始化AppSelectDialog实例。
     */
    private AppSelectDialog(){

    }

    /**
     * 处理show相关逻辑。
     */
    private void show(){
        appList = provider.queryAllAppInfo();
        clone_appList = new ArrayList<>(appList);
        Dialog full_screen_dialog = new Dialog(mContext, R.style.Theme_FPA_Dialog_FullScreen);

        ApplistRootBinding rootBinding = ApplistRootBinding.inflate(LayoutInflater.from(mContext), new FrameLayout(mContext), false);
        ViewGroup root = (ViewGroup) rootBinding.getRoot();

        var adapter = new RecyclerView.Adapter<>() {
            /**
             * 处理onCreateViewHolder相关回调。
             */
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                ApplistItemBinding itemBinding = ApplistItemBinding.inflate(LayoutInflater.from(mContext), parent, false);
                return new RecyclerView.ViewHolder(itemBinding.getRoot()) {
                };
            }

            /**
             * 处理onBindViewHolder相关回调。
             */
            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                IAppInfoProvider.AppInfo appInfo = clone_appList.get(position);
                ApplistItemBinding item = ApplistItemBinding.bind(holder.itemView);

                item.appitemName.setText(appInfo.name);
                item.appitemVersion.setText(mContext.getString(R.string.main_app_version_format, appInfo.versionName, String.valueOf(appInfo.versionCode)));
                item.appitemPkgname.setText(appInfo.packageName);

                item.appitemIcon.setImageDrawable(provider.getAppIconByPackageName(appInfo.packageName));

                holder.itemView.setOnClickListener(v-> {
                    full_screen_dialog.dismiss();
                    Patcher_PrePatch.doProcess(mContext, appInfo.apkPath, appInfo.splitPath, false);
                });
            }

            /**
             * 获取ItemCount相关信息。
             */
            @Override
            public int getItemCount() {
                return clone_appList.size();
            }
        };

        rootBinding.applistRootList.setLayoutManager(new LinearLayoutManager(mContext));
        rootBinding.applistRootList.setAdapter(adapter);

        rootBinding.applistRootSearchEdit.addTextChangedListener(new TextWatcher() {
            /**
             * 处理beforeTextChanged相关逻辑。
             */
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {

            }

            /**
             * 处理onTextChanged相关回调。
             */
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {

            }

            /**
             * 处理afterTextChanged相关逻辑。
             */
            @Override
            public void afterTextChanged(Editable s) {
                String text = s.toString().toLowerCase();

                clone_appList = new ArrayList<>();
                for (IAppInfoProvider.AppInfo appInfo : appList) {
                    if (appInfo.name.toLowerCase().contains(text) || appInfo.packageName.toLowerCase().contains(text)) {
                        clone_appList.add(appInfo);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        full_screen_dialog.setContentView(root);
        full_screen_dialog.show();
    }


}
