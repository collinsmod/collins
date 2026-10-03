plugins {
    id("collins.java-conventions")
}

base.archivesName = "collins-client-core"

dependencies {
    api(project(":core:protocol"))
    compileOnly(libs.gson)
    testImplementation(libs.gson)
}
