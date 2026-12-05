package fun.fpa.log;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.List;

import fun.fpa.databinding.LogViewerEntryItemBinding;

/**
 * LogViewerAdapter 适配器，负责列表项绑定与展示逻辑。
 */
final class LogViewerAdapter extends RecyclerView.Adapter<LogViewerAdapter.LogViewHolder> {
    private final ArrayList<LogModels.LogEntryItem> items = new ArrayList<>();

    /**
     * 初始化LogViewerAdapter实例。
     */
    LogViewerAdapter() {
        setHasStableIds(true);
    }

    /**
     * 处理replaceAll相关逻辑。
     */
    void replaceAll(List<LogModels.LogEntryItem> newItems) {
        items.clear();
        if (newItems != null && !newItems.isEmpty()) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    /**
     * 处理prepend相关逻辑。
     */
    void prepend(List<LogModels.LogEntryItem> olderItems) {
        if (olderItems == null || olderItems.isEmpty()) {
            return;
        }
        items.addAll(0, olderItems);
        notifyItemRangeInserted(0, olderItems.size());
    }

    /**
     * 处理onCreateViewHolder相关回调。
     */
    @NonNull
    @Override
    public LogViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LogViewerEntryItemBinding binding = LogViewerEntryItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new LogViewHolder(binding);
    }

    /**
     * 处理onBindViewHolder相关回调。
     */
    @Override
    public void onBindViewHolder(@NonNull LogViewHolder holder, int position) {
        LogModels.LogEntryItem item = items.get(position);
        holder.binding.logEntryTimestamp.setText(item.timestamp);
        holder.binding.logEntryContent.setText(item.getPreviewText());
        holder.binding.logEntryContent.setMaxLines(item.expanded ? Integer.MAX_VALUE : 1);
        holder.binding.logEntryContent.setEllipsize(item.expanded ? null : TextUtils.TruncateAt.END);
        holder.binding.logEntryExpandHint.setVisibility(View.GONE);
        holder.card.setOnClickListener(v -> {
            item.expanded = !item.expanded;
            notifyItemChanged(position);
        });
    }

    /**
     * 获取ItemId相关信息。
     */
    @Override
    public long getItemId(int position) {
        return items.get(position).stableId;
    }

    /**
     * 获取ItemCount相关信息。
     */
    @Override
    public int getItemCount() {
        return items.size();
    }

    /**
     * 负责LogViewHolder相关逻辑。
     */
    static final class LogViewHolder extends RecyclerView.ViewHolder {
        final LogViewerEntryItemBinding binding;
        final MaterialCardView card;

        /**
         * 初始化LogViewHolder实例。
         */
        LogViewHolder(LogViewerEntryItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            card = (MaterialCardView) binding.getRoot();
        }
    }
}

