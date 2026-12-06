package fun.fpa;

import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import fun.fpa.databinding.ApplistItemBinding;

/**
 * 已处理应用列表的适配器。
 *
 * 直接继承 RecyclerView.Adapter 而不是 ListAdapter：release 构建开启 R8 后，
 * ListAdapter/DiffUtil 的数据提交通路会被整体优化掉，submitList 的调用点消失，
 * 列表会恒为空。
 */
final class PatchedAppAdapter extends RecyclerView.Adapter<PatchedAppAdapter.ItemViewHolder> {

    /**
     * 列表项数据，同时携带长按操作需要的原始信息。
     */
    static final class Item {
        final String packageName;
        final String title;
        final String version;
        final Drawable icon;
        final long patchVersionCode;
        final String apkPath;
        final List<String> splitPath;
        final String appName;

        Item(String packageName, String title, String version, Drawable icon,
             long patchVersionCode, String apkPath, List<String> splitPath, String appName) {
            this.packageName = packageName;
            this.title = title;
            this.version = version;
            this.icon = icon;
            this.patchVersionCode = patchVersionCode;
            this.apkPath = apkPath;
            this.splitPath = splitPath;
            this.appName = appName;
        }
    }

    /**
     * 列表项交互回调，由宿主页面实现。
     */
    interface Listener {
        void onItemClick(Item item);

        boolean onItemLongClick(Item item);
    }

    private final List<Item> items = new ArrayList<>();
    private final Listener listener;

    PatchedAppAdapter(Listener listener) {
        this.listener = listener;
        // 用包名做稳定 ID：列表刷新时 RecyclerView 能认出「还是原来那一条」，
        // 减少整表重建引起的闪烁和重复绑定
        setHasStableIds(true);
    }

    /**
     * 整体替换数据。条目数量不多，直接刷新即可。
     */
    void submit(List<Item> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).packageName.hashCode();
    }

    @NonNull
    @Override
    public ItemViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ApplistItemBinding binding = ApplistItemBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ItemViewHolder(binding, listener);
    }

    @Override
    public void onBindViewHolder(@NonNull ItemViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    static final class ItemViewHolder extends RecyclerView.ViewHolder {
        private final ApplistItemBinding binding;
        private Item boundItem;

        // 点击回调只注册一次，绑定阶段不再重复创建 lambda
        ItemViewHolder(ApplistItemBinding binding, Listener listener) {
            super(binding.getRoot());
            this.binding = binding;
            binding.getRoot().setOnClickListener(v -> {
                if (boundItem != null) {
                    listener.onItemClick(boundItem);
                }
            });
            binding.getRoot().setOnLongClickListener(v -> {
                if (boundItem != null) {
                    return listener.onItemLongClick(boundItem);
                }
                return false;
            });
        }

        void bind(Item item) {
            boundItem = item;
            binding.appitemIcon.setImageDrawable(item.icon);
            binding.appitemName.setText(item.title);
            binding.appitemVersion.setText(item.version);
            binding.appitemPkgname.setText(item.packageName);
        }
    }
}
