package com.wumin.ui2;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class BuiltinUi2ControlsTest {
    @Test
    public void ui2TypesAreRegistered() {
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("text"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("button"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("checkbox"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("slider"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("card"));
    }

    @Test
    public void batchBuilderAliasesAreRegistered() {
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("Text"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("EditText"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("CheckBox"));
        assertNotNull(PythonUI2ControlRegistry.getBuiltin("Linear"));
    }

    @Test
    public void customNamespaceIsSeparate() {
        assertNull(PythonUI2ControlRegistry.getBuiltin("custom"));
        assertNull(PythonUI2ControlRegistry.get("text"));
    }
}
