package com.wumin.tools;

import com.tencent.mm.resourceproguard.InputParam;
import com.tencent.mm.resourceproguard.Main;

import java.util.ArrayList;
import java.util.Arrays;

public final class ResGuardRunner {
    private static final String RESOURCE_PACKAGE = "com.wumin.wuminpy";

    private ResGuardRunner() {
    }

    public static void main(String[] args) {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: ResGuardRunner <input-apk> <output-dir>");
        }

        ArrayList<String> whiteList = new ArrayList<>(Arrays.asList(
                res("string.app_name"),
                res("mipmap.ic_launcher"),
                res("mipmap.ic_launcher_round"),
                res("drawable.ic_launcher_background"),
                res("drawable.ic_launcher_foreground"),
                res("xml.file_paths"),
                res("navigation.*"),
                res("layout.*"),
                res("style.Theme_Wuminpy*"),
                res("style.Theme.Material*"),
                res("style.Widget.Material*"),
                res("style.Widget.AppCompat*"),
                res("attr.*")
        ));

        ArrayList<String> compressPatterns = new ArrayList<>(Arrays.asList(
                "resources.arsc",
                "*.png",
                "*.jpg",
                "*.jpeg",
                "*.webp"
        ));

        InputParam inputParam = new InputParam.Builder()
                .setApkPath(args[0])
                .setOutBuilder(args[1])
                .setUseSign(false)
                .setUse7zip(false)
                .setKeepRoot(false)
                .setMergeDuplicatedRes(true)
                .setWhiteList(whiteList)
                .setCompressFilePattern(compressPatterns)
                .setMinSDKVersion(26)
                .setTargetSDKVersion(28)
                .create();

        Main.gradleRun(inputParam);
    }

    private static String res(String name) {
        return RESOURCE_PACKAGE + ".R." + name;
    }
}
