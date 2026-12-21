package org.catrobat.catroid.raptor.lod;

public class NativeLODGenerator {
    /**
     * `libcatroid.so` also links against the MNN, ONNX and Python runtime
     * libraries, so it can be unloadable in a stripped export. LOD generation
     * then simply does not happen; callers must check [isAvailable].
     */
    private static final boolean AVAILABLE;

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("catroid");
            loaded = true;
        } catch (UnsatisfiedLinkError error) {
            loaded = false;
        }
        AVAILABLE = loaded;
    }

    /** True when the native mesh simplifier can be used. */
    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static native short[] nativeSimplifyMesh(
            float[] vertices, int vertexStrideFloats, int normalOffsetFloats,
            short[] indices, float targetRatio
    );
}
