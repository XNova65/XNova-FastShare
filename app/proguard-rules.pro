# FastShare currently has no custom shrinker rules.

# Double Snap: MediaPipe calls its Java classes from native code, so keep them; its build-time helpers
# (AutoValue, JavaPoet) reference javax.lang.model, which isn't on Android and isn't used at run time.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn javax.lang.model.**
-dontwarn autovalue.shaded.**
-dontwarn com.google.auto.value.**
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
-dontwarn com.google.mediapipe.proto.**
# MediaPipe logs through Flogger, which finds its caller by walking the stack: keep its names.
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**
