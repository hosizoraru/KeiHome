package os.kei.buildlogic

import androidx.baselineprofile.gradle.producer.BaselineProfileProducerExtension
import com.android.build.api.dsl.TestExtension
import com.android.build.api.variant.TestAndroidComponentsExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.java.TargetJvmEnvironment
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

/** Configures the `:baselineprofile` test module against `:app` on the shared AGP/Kotlin classpath. */
class KeiHomeBaselineProfilePlugin : Plugin<Project> {
  override fun apply(project: Project) {
    project.pluginManager.apply("com.android.test")
    project.pluginManager.apply("androidx.baselineprofile")

    val testAndroid = project.extensions.getByType(TestExtension::class.java)
    with(testAndroid) {
      namespace = "os.kei.hyper.home.baselineprofile"
      compileSdk = 37
      compileSdkMinor = 2
      buildToolsVersion = "38.0.0-rc1"
      defaultConfig {
        minSdk = 37
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
      }
      compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
      }
      targetProjectPath = ":app"
    }

    project.extensions.configure(BaselineProfileProducerExtension::class.java) { producer ->
      producer.useConnectedDevices = true
    }

    project.extensions.getByType(TestAndroidComponentsExtension::class.java).onVariants { variant ->
      val loader = variant.artifacts.getBuiltArtifactsLoader()
      variant.instrumentationRunnerArguments.put(
        "targetAppId",
        variant.testedApks.map { loader.load(it)?.applicationId ?: "os.kei.hyper.home" },
      )
    }

    project.configurations.matching { it.name.endsWith("TestedApks") }.configureEach { config ->
      config.attributes.attribute(
        TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
        project.objects.named(TargetJvmEnvironment::class.java, TargetJvmEnvironment.ANDROID),
      )
      config.attributes.attribute(
        KotlinPlatformType.attribute,
        KotlinPlatformType.androidJvm,
      )
    }

    project.tasks.withType(KotlinJvmCompile::class.java).configureEach { task ->
      task.compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    }

    project.tasks.matching { it.name.startsWith("connected") && it.name.endsWith("AndroidTest") }.configureEach { task ->
      task.doFirst {
        check(project.findProperty("keihome.allowUtpBaselineProfile")?.toString() == "true") {
          "Use scripts/generate-baseline-profile-device.py on live devices to avoid AGP UTP uninstalling the app; " +
            "pass -Pkeihome.allowUtpBaselineProfile=true only on disposable AVDs."
        }
      }
    }
  }
}
