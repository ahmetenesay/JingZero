package net.chiretallyn.shaderc.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.shaderc.Shaderc;
import java.lang.foreign.MemorySegment;

/** Base SPIR-V Shaderc compilation exception directly bound to {@link Shaderc} status codes. */
public class ShaderCompileException extends JingZeroException {
    public ShaderCompileException(String message) { super("shaderc", 0, "SHADERC_ERROR", message, null); }
    public ShaderCompileException(String message, Throwable cause) { super("shaderc", 0, "SHADERC_ERROR", message, cause); }
    public ShaderCompileException(int status, String message) { super("shaderc", status, describeError(status), message, null); }
    public ShaderCompileException(int status, String errName, String message, Throwable cause) { super("shaderc", status, errName, message, cause); }

    public static void checkStatus(int status, String shaderName, String diagnostics) {
        if (status == Shaderc.shaderc_compilation_status_success()) return;
        String detail = (diagnostics != null && !diagnostics.isEmpty()) ? (" -> " + diagnostics) : "";
        if (status == Shaderc.shaderc_compilation_status_invalid_stage()) throw new ShaderStageException(status, shaderName + " invalid shader stage" + detail);
        if (status == Shaderc.shaderc_compilation_status_transformation_error()) throw new OptimizationFailedException(status, shaderName + " SPIR-V optimization failed" + detail);
        if (status == Shaderc.shaderc_compilation_status_validation_error()) throw new SpirvLinkException(status, shaderName + " SPIR-V validation failed" + detail);
        throw new ShaderCompileException(status, shaderName + " compilation failed" + detail);
    }

    public static void checkResult(MemorySegment compilationResult, String shaderName) {
        if (compilationResult == null || compilationResult.equals(MemorySegment.NULL)) {
            throw new ShaderCompileException(Shaderc.shaderc_compilation_status_null_result_object(), shaderName + " returned NULL shaderc result");
        }
        int status = Shaderc.shaderc_result_get_compilation_status(compilationResult);
        if (status == Shaderc.shaderc_compilation_status_success()) return;
        MemorySegment errPtr = Shaderc.shaderc_result_get_error_message(compilationResult);
        String msg = (errPtr != null && !errPtr.equals(MemorySegment.NULL)) ? errPtr.reinterpret(4096L).getString(0L) : "";
        checkStatus(status, shaderName, msg);
    }

    public static String describeError(int status) {
        if (status == Shaderc.shaderc_compilation_status_success()) return "shaderc_compilation_status_success";
        if (status == Shaderc.shaderc_compilation_status_invalid_stage()) return "shaderc_compilation_status_invalid_stage";
        if (status == Shaderc.shaderc_compilation_status_compilation_error()) return "shaderc_compilation_status_compilation_error";
        if (status == Shaderc.shaderc_compilation_status_validation_error()) return "shaderc_compilation_status_validation_error";
        if (status == Shaderc.shaderc_compilation_status_transformation_error()) return "shaderc_compilation_status_transformation_error";
        if (status == Shaderc.shaderc_compilation_status_configuration_error()) return "shaderc_compilation_status_configuration_error";
        return "shaderc_status(" + status + ")";
    }
}