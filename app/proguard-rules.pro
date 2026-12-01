# JNI entry points in our locally built native libraries resolve these names.
-keep class com.tools123.epubreader.data.offline.NativeLlama { *; }
-keepclasseswithmembers,includedescriptorclasses class com.tools123.epubreader.** {
    native <methods>;
}
# Native token streaming invokes Function1.invoke(Object) reflectively.
-keepclassmembers class * implements kotlin.jvm.functions.Function1 {
    public java.lang.Object invoke(java.lang.Object);
}
# WebView calls these methods by their JavaScript names.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# The bundled Sherpa JNI layer reflects config constructors, fields and callbacks.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ONNX Runtime JNI finds TensorInfo/OnnxJavaType and constructs values by their
# original class/member names. Keeping native methods alone is insufficient:
# convertToTensorInfo aborts the VM when FindClass returns null in minified builds.
-keep class ai.onnxruntime.** { *; }

# PDFBox's optional JP2 plug-in is absent by design. PDF rendering is handled by pdfcraft.
# JPXFilter checks Class.forName and reports MissingImageReaderException without it.
# No global dontwarn: all other missing classes must still fail the release build.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder

-keep class dev.imgedig.cv.ImgEngine { native <methods>; }
