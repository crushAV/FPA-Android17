package fun.fpa;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.documentfile.provider.DocumentFile;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.InputStream;
import java.util.List;

import fun.fpa.R;
import fun.fpa.patcher.SignConfig;
import fun.fpa.provider.SignatureProvider;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.SystemFileSelector;
import fun.fpa.databinding.SignatureEditBinding;
import fun.fpa.databinding.SignaturePreEditBinding;

/**
 * SignatureEditDialog 对话框，负责相关配置或提示交互。
 */
@SuppressLint("ResourceType")
public class SignatureEditDialog {
    /**
     * 创建Dialog相关内容。
     */
    public static void createDialog(Context context){
        SignatureEditDialog dialog = new SignatureEditDialog();
        dialog.mContext = context;
        dialog.show();
    }
    private Context mContext;
    private LinearLayout ll;
    /**
     * 处理show相关逻辑。
     */
    private void show(){
        Dialog mDialog = new Dialog(mContext, R.style.Theme_FPA_Dialog_FullScreen);
        SignatureEditBinding editBinding = SignatureEditBinding.inflate(LayoutInflater.from(mContext), new FrameLayout(mContext), false);
        ViewGroup root = (ViewGroup) editBinding.getRoot();
        editBinding.btnAdd.setOnClickListener(v -> SystemFileSelector.selectFiles(mContext.getString(R.string.signature_select_file_title),"*/*", this::preAddSign));

        ll = editBinding.signContent;

        updateList();
        mDialog.setContentView(root);
        mDialog.show();
    }
    /**
     * 更新List相关状态。
     */
    private void updateList(){
        ll.removeAllViews();
        List<SignConfig> sigConfigs = SignatureProvider.getSignatures();
        for (SignConfig config : sigConfigs) {
            if (!TextUtils.isEmpty(config.p_custom_id)){
                boolean builtin = SignatureProvider.isBuiltin(config.p_custom_id);
                TextView sign_item = new TextView(mContext);
                sign_item.setText(builtin
                        ? mContext.getString(R.string.signature_item_builtin_format, config.name, config.alias)
                        : mContext.getString(R.string.signature_item_format, config.name, config.alias));
                sign_item.setTextSize(18);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = 32;
                lp.bottomMargin = 32;
                sign_item.setGravity(Gravity.CENTER);
                ll.addView(sign_item, lp);

                // 内置签名随 APK 分发，口令与别名固定，不提供编辑入口。
                if (!builtin) {
                    sign_item.setOnClickListener(v -> preEditSign(config));
                }
            }
        }
    }
    /**
     * 处理preEditSign相关逻辑。
     */
    public void preEditSign(SignConfig config){
        SignaturePreEditBinding preBinding = SignaturePreEditBinding.inflate(LayoutInflater.from(mContext));

        preBinding.signatureInputKey.setText(config.key);
        preBinding.signatureInputAlias.setText(config.alias);
        preBinding.signatureInputAliasKey.setText(config.aliasKey);
        preBinding.signatureInputName.setText(config.name);

        new MaterialAlertDialogBuilder(mContext)
                .setTitle(R.string.signature_edit_title)
                .setView(preBinding.getRoot())
                .setPositiveButton(R.string.dialog_save, (dialog, which) -> {
                    String key = preBinding.signatureInputKey.getText().toString();
                    String alias = preBinding.signatureInputAlias.getText().toString();
                    String alias_key = preBinding.signatureInputAliasKey.getText().toString();
                    String name = preBinding.signatureInputName.getText().toString();

                    config.key = key;
                    config.alias = alias;
                    config.aliasKey = alias_key;
                    config.name = name;

                    try {
                        SignatureProvider.updateCustomSignature(config);
                        Toast.makeText(mContext, R.string.signature_saved , Toast.LENGTH_SHORT).show();
                        updateList();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }).setNeutralButton(R.string.dialog_delete, (dialog, which) -> {
                    if (SignatureProvider.isBuiltin(config.p_custom_id)) {
                        return;
                    }
                    SignatureProvider.removeCustomSignature(config.p_custom_id);
                    updateList();
                })
                .show();
    }
    /**
     * 处理preAddSign相关逻辑。
     */
    public void preAddSign(DocumentFile doc){
        SignaturePreEditBinding preBinding = SignaturePreEditBinding.inflate(LayoutInflater.from(mContext));

        new MaterialAlertDialogBuilder(mContext)
                .setTitle(R.string.signature_edit_title)
                .setView(preBinding.getRoot())
                .setPositiveButton(R.string.dialog_save, (dialog, which) -> {
                    String key = preBinding.signatureInputKey.getText().toString();
                    String alias = preBinding.signatureInputAlias.getText().toString();
                    String alias_key = preBinding.signatureInputAliasKey.getText().toString();
                    String name = preBinding.signatureInputName.getText().toString();

                    SignConfig config = new SignConfig();
                    config.key = key;
                    config.alias = alias;
                    config.aliasKey = alias_key;
                    config.name = name;

                    try {
                        InputStream ins = mContext.getContentResolver().openInputStream(doc.getUri());
                        if (ins == null) {
                            throw new IllegalStateException("signature file stream is null");
                        }
                        byte[] data;
                        try (ins) {
                            data = DataUtils.readAllBytes(ins);
                        }
                        SignatureProvider.addNewCustomSignature(config, data);
                        Toast.makeText(mContext, R.string.signature_saved , Toast.LENGTH_SHORT).show();
                        updateList();
                    } catch (Exception e) {
                        Log.d("SignatureEditDialog", Log.getStackTraceString(e));
                        Toast.makeText(mContext, mContext.getString(R.string.signature_save_failed_format, e), Toast.LENGTH_SHORT).show();
                    }


                }).show();
    }
}
