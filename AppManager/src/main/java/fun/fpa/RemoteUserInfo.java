package fun.fpa;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.Nullable;

/**
 * 负责RemoteUserInfo相关逻辑。
 */
public class RemoteUserInfo implements Parcelable {
    public int id;
    @Nullable
    public String name;

    /**
     * 初始化RemoteUserInfo实例。
     */
    public RemoteUserInfo() {
    }

    /**
     * 初始化RemoteUserInfo实例。
     */
    protected RemoteUserInfo(Parcel in) {
        id = in.readInt();
        name = in.readString();
    }

    public static final Creator<RemoteUserInfo> CREATOR = new Creator<>() {
        /**
         * 创建FromParcel相关内容。
         */
        @Override
        public RemoteUserInfo createFromParcel(Parcel in) {
            return new RemoteUserInfo(in);
        }

        /**
         * 处理newArray相关逻辑。
         */
        @Override
        public RemoteUserInfo[] newArray(int size) {
            return new RemoteUserInfo[size];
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
        dest.writeInt(id);
        dest.writeString(name);
    }
}

