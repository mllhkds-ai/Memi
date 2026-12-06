# Memi release 的 R8 保留规则。
#
# 大部分依赖自带 consumer 规则（Ktor、OpenAI、kotlinx.serialization、协程、Koin、
# androidx.sqlite），默认的 proguard-android-optimize.txt 又覆盖了 Activity/Receiver/
# Application 与 native 方法。这里只补应用自己的约定，尽量少写 -keep：
# 每多一条无差别保留，就是把刚压缩下来的体积还回去。

# R8 full mode 默认会删掉运行时注解，而序列化与依赖注入要靠它们分辨类型。
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

# 枚举常量名会以字符串形式落进 SQLite 和备份 JSON（见 shared:data 的 Mappers.fromName），
# 重命名会让上一个版本写下的数据读不回来，也让不同版本的包互相读不懂对方的数据。
# 只保住名字，不阻止裁剪/优化，体积代价可以忽略。
-keepclassmembernames enum com.memi.** {
    static *** *;
}

# Shizuku 可选增强：UserService 的类名由服务端按字符串加载，AIDL 的 Stub 也不能被裁掉。
# 只影响这个入口，不阻止其它代码优化。
-keep class com.memi.android.shizuku.MemiShellService { *; }
-keep interface com.memi.android.shizuku.IMemiShell { *; }
-keep class rikka.shizuku.** { *; }
