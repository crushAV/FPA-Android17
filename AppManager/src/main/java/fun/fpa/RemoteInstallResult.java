package fun.fpa;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.Nullable;

/**
 * 负责RemoteInstallResult相关逻辑。
 */
public class RemoteInstallResult implements Parcelable {
    public boolean success;
    public int status;
    @Nullable
    public String statusMessage;
    @Nullable
    public String packageName;

    /**
     * 初始化RemoteInstallResult实例。
     */
    public RemoteInstallResult() {
    }

    /**
     * 初始化RemoteInstallResult实例。
     */
    protected RemoteInstallResult(Parcel in) {
        success = in.readByte() != 0;
        status = in.readInt();
        statusMessage = in.readString();
        packageName = in.readString();
    }

    public static final Creator<RemoteInstallResult> CREATOR = new Creator<>() {
        /**
         * 创建FromParcel相关内容。
         */
        @Override
        public RemoteInstallResult createFromParcel(Parcel in) {
            return new RemoteInstallResult(in);
        }

        /**
         * 处理newArray相关逻辑。
         */
        @Override
        public RemoteInstallResult[] newArray(int size) {
            return new RemoteInstallResult[size];
        }
    };

    /**
     * 处理describeContents相关逻辑。
     */
    @Override
    public int describeContents() {
        return 0;
    }

    /**
     * 写入ToParcel相关内容。
     */
    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeByte((byte) (success ? 1 : 0));
        dest.writeInt(status);
        dest.writeString(statusMessage);
        dest.writeString(packageName);
    }

    /**
     * 获取DisplayMessage相关信息。
     */
    public String getDisplayMessage() {
        if (statusMessage != null && !statusMessage.isEmpty()) {
            return statusMessage;
        }
        return success ? "安装成功" : "安装失败";
    }
}

