plugins {
  alias(libs.plugins.kotlin.jvm)
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  compileOnly(libs.org.json)
  testImplementation(libs.junit)
  testImplementation(libs.org.json)
}
