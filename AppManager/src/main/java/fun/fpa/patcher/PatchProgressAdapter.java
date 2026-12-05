package fun.fpa.patcher;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;

import java.util.List;

import fun.fpa.R;
import fun.fpa.databinding.PatchProgressItemBinding;

/**
 * PatchProgressAdapter 适配器，负责列表项绑定与展示逻辑。
 */
public class PatchProgressAdapter extends RecyclerView.Adapter<PatchProgressAdapter.ProgressViewHolder> {
    private final List<PatchProgressItem> items;

    /**
     * 初始化PatchProgressAdapter实例。
     */
    public PatchProgressAdapter(List<PatchProgressItem> items) {
        this.items = items;
        setHasStableIds(true);
    }

    /**
     * 处理onCreateViewHolder相关回调。
     */
    @NonNull
    @Override
    public ProgressViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        PatchProgressItemBinding binding = PatchProgressItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new ProgressViewHolder(binding);
    }

    /**
     * 处理onBindViewHolder相关回调。
     */
    @Override
    public void onBindViewHolder(@NonNull ProgressViewHolder holder, int position) {
        PatchProgressItem item = items.get(position);
        holder.binding.patchProgressTitle.setText(item.title);
        holder.binding.patchProgressStatusChip.setText(getStatusLabel(holder.itemView, item.status));

        int chipBackgroundColor;
        int chipTextColor;
        int strokeColor;
        switch (item.status) {
            case AppPatchHandler.STAGE_STATUS_RUNNING:
                chipBackgroundColor = R.color.patch_progress_running_bg;
                chipTextColor = R.color.patch_progress_running_text;
                strokeColor = R.color.patch_progress_running_stroke;
                break;
            case AppPatchHandler.STAGE_STATUS_SUCCESS:
                chipBackgroundColor = R.color.patch_progress_success_bg;
                chipTextColor = R.color.patch_progress_success_text;
                strokeColor = R.color.patch_progress_success_stroke;
                break;
            case AppPatchHandler.STAGE_STATUS_FAILED:
                chipBackgroundColor = R.color.patch_progress_failed_bg;
                chipTextColor = R.color.patch_progress_failed_text;
                strokeColor = R.color.patch_progress_failed_stroke;
                break;
            default:
                chipBackgroundColor = R.color.patch_progress_pending_bg;
                chipTextColor = R.color.patch_progress_pending_text;
                strokeColor = R.color.patch_progress_pending_stroke;
                break;
        }

        int background = ContextCompat.getColor(holder.itemView.getContext(), chipBackgroundColor);
        int text = ContextCompat.getColor(holder.itemView.getContext(), chipTextColor);
        int stroke = ContextCompat.getColor(holder.itemView.getContext(), strokeColor);

        holder.binding.patchProgressStatusChip.setChipBackgroundColor(ColorStateList.valueOf(background));
        holder.binding.patchProgressStatusChip.setTextColor(text);
        holder.binding.patchProgressStatusChip.setChipStrokeColor(ColorStateList.valueOf(stroke));
        holder.binding.patchProgressIndicatorBar.setBackgroundColor(stroke);
        ((MaterialCardView) holder.itemView).setStrokeColor(stroke);
    }

    /**
     * 获取ItemId相关信息。
     */
    @Override
    public long getItemId(int position) {
        return items.get(position).stageId;
    }

    /**
     * 获取ItemCount相关信息。
     */
    @Override
    public int getItemCount() {
        return items.size();
    }

    /**
     * 更新Stage相关状态。
     */
    public PatchProgressItem updateStage(int stageId, int status) {
        for (int i = 0; i < items.size(); i++) {
            PatchProgressItem item = items.get(i);
            if (item.stageId == stageId) {
                item.status = status;
                notifyItemChanged(i);
                return item;
            }
        }
        return null;
    }

    /**
     * 查找Item相关内容。
     */
    public PatchProgressItem findItem(int stageId) {
        for (PatchProgressItem item : items) {
            if (item.stageId == stageId) {
                return item;
            }
        }
        return null;
    }

    /**
     * 获取StatusLabel相关信息。
     */
    private CharSequence getStatusLabel(View view, int status) {
        if (status == AppPatchHandler.STAGE_STATUS_RUNNING) {
            return view.getContext().getString(R.string.patch_progress_status_running);
        }
        if (status == AppPatchHandler.STAGE_STATUS_SUCCESS) {
            return view.getContext().getString(R.string.patch_progress_status_success);
        }
        if (status == AppPatchHandler.STAGE_STATUS_FAILED) {
            return view.getContext().getString(R.string.patch_progress_status_failed);
        }
        return view.getContext().getString(R.string.patch_progress_status_pending);
    }

    /**
     * 负责ProgressViewHolder相关逻辑。
     */
    static class ProgressViewHolder extends RecyclerView.ViewHolder {
        final PatchProgressItemBinding binding;

        /**
         * 初始化ProgressViewHolder实例。
         */
        ProgressViewHolder(PatchProgressItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}


