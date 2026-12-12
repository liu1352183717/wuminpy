package com.wumin.plugin.sdk;

import android.os.Parcel;
import android.os.Parcelable;

public class PluginInfo implements Parcelable {

    public String pluginId;
    public String pluginName;
    public String versionName;
    public int versionCode;
    public String description;
    public String author;
    public String pluginType;
    public String packageName;
    public String serviceClassName;
    public String entryPoint;
    public String apkPath;
    public int priority;
    public long installedTimestamp;

    public PluginInfo() {}

    protected PluginInfo(Parcel in) {
        pluginId = in.readString();
        pluginName = in.readString();
        versionName = in.readString();
        versionCode = in.readInt();
        description = in.readString();
        author = in.readString();
        pluginType = in.readString();
        packageName = in.readString();
        serviceClassName = in.readString();
        entryPoint = in.readString();
        apkPath = in.readString();
        priority = in.readInt();
        installedTimestamp = in.readLong();
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(pluginId);
        dest.writeString(pluginName);
        dest.writeString(versionName);
        dest.writeInt(versionCode);
        dest.writeString(description);
        dest.writeString(author);
        dest.writeString(pluginType);
        dest.writeString(packageName);
        dest.writeString(serviceClassName);
        dest.writeString(entryPoint);
        dest.writeString(apkPath);
        dest.writeInt(priority);
        dest.writeLong(installedTimestamp);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<PluginInfo> CREATOR = new Creator<PluginInfo>() {
        @Override
        public PluginInfo createFromParcel(Parcel in) {
            return new PluginInfo(in);
        }

        @Override
        public PluginInfo[] newArray(int size) {
            return new PluginInfo[size];
        }
    };
}
