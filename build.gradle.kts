import org.gradle.api.GradleException
import org.gradle.api.tasks.Copy

plugins {
    id("com.android.application") version "9.1.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

android {
    namespace = "com.roomarchive.server"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.roomarchive.server"
        minSdk = 24
        targetSdk = 33
        versionCode = 681
        versionName = "5.6.121"
        multiDexEnabled = true
        ndk {
            // 仅保留真机常用 ABI；剔除 x86 / x86_64（避免混入 androidx.graphics.path 等 x86 so）
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    sourceSets["main"].apply {
        manifest.srcFile("AndroidManifest.xml")
        java.srcDirs("src", "src_extra")
        kotlin.srcDirs("kt")
        res.srcDirs("res")
        assets.srcDirs("build-assets")
        jniLibs.srcDirs("build-jni")
    }

    buildFeatures { compose = true }

    signingConfigs {
        create("ik") {
            storeFile = file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // 有 JS 桥 / 反射 / Shizuku，全量混淆风险高；不开 R8，也不做资源压缩
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("ik")
        }
        debug { signingConfig = signingConfigs.getByName("ik") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint { abortOnError = false }

    packaging {
        resources.excludes += setOf("META-INF/*", "META-INF/versions/**", "**/module-info.class")
        jniLibs.useLegacyPackaging = true
    }
}

// ---------------------------------------------------------------------------
// 资源 / 原生库任务化
// 旧 build.sh 里手工 cp 到 build-assets/、build-jni/ 的步骤改为 Gradle 任务：
// 打包前由任务按白名单生成，clean 后一条命令可完整重建。
// ---------------------------------------------------------------------------

/** assets 打包白名单（本体资源 + 广告拦截规则；大资源走扩展包） */
val assetWhitelist = listOf(
    // 本体只留“打开就能用”的小资源；大资源全部走扩展包。
    "plugin_placeholder.html",
    // 5.6.112：PC 局域网看板页面（手机起服务，电脑浏览器打开）
    "netcap_board.html",
    // 5.6.101：包内自带最新公告，三个线上源全挂时用它兜底
    "notice_builtin.json",
    // 开发者后台不再是明文 HTML：assets 里只放 AES-GCM 密文 ik_panel.bin，
    // 运行时由 libikguard.so 按 APK 签名派生密钥、内存解密（见 PanelLoader.java）
    "ik_panel.bin", "playcmd.html", "adblock_rules.json",
    // 英文界面词典：中文原文 -> 英文，改词不用动代码
    "i18n_en.json",
    // 5.5.202：快传网页端（免装接收）整页换成这个文件，只在运行时替换 {{CODE}} / {{NAME}}
    "ikshare_web.html",
    "adblock/lists.json", "adblock/README.txt",
    "adblock/adguard_dns.bin", "adblock/adguard_mobile.bin", "adblock/anti_ad.bin", "adblock/easylist_cn.bin",
    // 魔方还原器：内置兜底页面；插件 cube 已安装时优先读取插件，支持 3D 上色 / 六面拍照 / 实时扫描
    "cube.html",
    // 3D 建家模拟器：内置兜底页面；插件 house3d 已安装时优先读取插件
    "house3d.html", "house3d.js", "three.min.js",
    // 世界大战必须内置，不能再依赖插件目录；插件缺文件时入口会直接退出
    "worldwar.html", "worldwar.data.js", "worldwar.engine.js", "ik-orient.js",
    // 流体玻璃：fluidglass-ui 原版单文件 Demo + 许可与说明，Apache-2.0 原件直跑
    "fluidglass/index.html", "fluidglass/LICENSE", "fluidglass/README.zh-CN.md"
)

val generateBuildAssets by tasks.registering(Copy::class) {
    description = "按白名单把本体必需的小资源复制到 build-assets/"
    group = "ik"
    from("assets")
    into("build-assets")
    include(assetWhitelist)
    include("LICENSE", "NOTICE", "OPEN_SOURCE.md")
    doFirst {
        // 清理旧产物，避免上一次构建残留的文件被打进 APK
        file("build-assets").deleteRecursively()
        assetWhitelist.forEach { name ->
            val src = file("assets/$name")
            if (!src.isFile) throw GradleException("缺少白名单资源 assets/$name")
        }
    }
}

val generateBuildJni by tasks.registering {
    description = "按 ABI 组装 build-jni/（含 arm64 的 libllama-cli.so，由 assets/llama-cli 改名进入）"
    group = "ik"

    val jniRoot = layout.projectDirectory.dir("build-jni")
    val lgJni = layout.projectDirectory.dir("libs/liquidglass/ex/jni")
    val tfJni = layout.projectDirectory.dir("libs/ext/tflite/jni")
    val llamaCli = layout.projectDirectory.file("assets/llama-cli")

    outputs.dir(jniRoot)

    doLast {
        val abis = listOf("arm64-v8a", "armeabi-v7a")
        // 清理旧产物，避免残留上一次构建的 so
        jniRoot.asFile.deleteRecursively()

        for (abi in abis) {
            val outDir = jniRoot.dir(abi).asFile
            outDir.mkdirs()

            val gauss = lgJni.dir(abi).file("libnativegauss.so").asFile
            val tflite = tfJni.dir(abi).file("libtensorflowlite_jni.so").asFile
            listOf(gauss, tflite).forEach { f ->
                if (!f.isFile) throw GradleException("缺少原生库 ${f.path}")
                f.copyTo(outDir.resolve(f.name), overwrite = true)
            }

            // 手机内 ADB：SPAKE2 配对库 + Conscrypt TLS exporter 原生库
            val adbPair = layout.projectDirectory.dir("libs/adb-pair").dir(abi).file("libadb.so").asFile
            val conscrypt = layout.projectDirectory.dir("libs/ext/conscrypt")
                .file("libconscrypt_jni-$abi.so").asFile
            listOf(adbPair, conscrypt).forEach { f ->
                if (!f.isFile) throw GradleException("缺少原生库 ${f.path}")
            }
            adbPair.copyTo(outDir.resolve("libadb.so"), overwrite = true)
            conscrypt.copyTo(outDir.resolve("libconscrypt_jni.so"), overwrite = true)

            // 本地管理页密钥派生模块（jni/ikguard.c 编译产物，脚本：scripts/build-ikguard.sh）
            val guard = layout.projectDirectory.dir("libs/ikguard").dir(abi).file("libikguard.so").asFile
            if (!guard.isFile) throw GradleException("缺少原生库 ${guard.path}（先跑 scripts/build-ikguard.sh）")
            guard.copyTo(outDir.resolve("libikguard.so"), overwrite = true)
        }

        // llama-cli 是可执行内核：Android 10+ 禁止执行应用数据目录文件，
        // 必须作为 arm64-v8a 的原生库 libllama-cli.so 进 jniLibs，不能再当 asset 打包。
        if (!llamaCli.asFile.isFile) throw GradleException("缺少 assets/llama-cli")
        val llamaOut = jniRoot.dir("arm64-v8a").file("libllama-cli.so").asFile
        llamaCli.asFile.copyTo(llamaOut, overwrite = true)
        llamaOut.setExecutable(true)

        // RVC 引擎：mobile-rvc 的 arm64 原生库（MIT）。32 位设备不支持 RVC，普通变声不受影响。
        val rvcRoot = layout.projectDirectory.dir("libs/rvc/arm64-v8a")
        for (name in listOf("librvc.so", "libonnxruntime.so", "libc++_shared.so")) {
            val f = rvcRoot.file(name).asFile
            if (!f.isFile) throw GradleException("缺少 RVC 原生库 ${f.path}")
            f.copyTo(jniRoot.dir("arm64-v8a").file(name).asFile, overwrite = true)
        }
    }
}

// 打包流程前保证生成任务已执行（mergeAssets / mergeJniLibFolders 依赖）
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(generateBuildAssets, generateBuildJni)
}

// clean 时一并删除任务生成的目录
tasks.named("clean") {
    delete("build-assets", "build-jni")
}

dependencies {
    // Compose 1.8.0：与 Haze 1.6.x 的编译基线对齐（Haze 2.x 需要 Compose 1.12 / Kotlin 2.4，暂不升级）
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")

    // 真实背景模糊玻璃：仅用于底部导航栏等少量悬浮玻璃面
    implementation("dev.chrisbanes.haze:haze:1.6.10")

    // shizuku / shared jar 与 src_extra 下的 rikka/shizuku、rikka/sui 源码完全重叠，
    // 不再作为依赖引入（避免 mergeDexRelease duplicate classes）；对应类由源码编译。
    // aidl 接口 jar（moe.shizuku.server.*）源码侧没有，保留。
    implementation(files("libs/ext/aidl/classes.jar"))
    implementation(files("libs/ext/zxing-core-3.5.3.jar"))
    implementation(files("libs/liquidglass/ex/classes.jar"))
    implementation(files("libs/ext/tflite/classes.jar"))
    implementation(files("libs/ext/tflite-api/classes.jar"))
    implementation(files("libs/jsch-0.1.55.jar"))
    implementation(files("libs/zip4j-2.11.5.jar"))
    // 手机内 ADB 配对：TLS exporter 用 Conscrypt 公共 API，避免反射平台隐藏类
    implementation(files("libs/ext/conscrypt/classes.jar"))
}
