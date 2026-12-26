package com.wumin.shizuku;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class TerminalCommandTest {
    @Test public void onlyFixedSystemExecutables() {
        for (String name : new String[]{"pm", "am", "input", "dumpsys"}) {
            assertEquals("/system/bin/" + name, TerminalCommand.executable(name));
        }
        for (String name : new String[]{"sh", "id", "cmd", "/system/bin/pm", "pm;id", "../pm", "pm "}) {
            try {
                TerminalCommand.executable(name);
                fail(name);
            } catch (SecurityException expected) {
                // The service checks the executable independently of the UI.
            }
        }
    }
}
