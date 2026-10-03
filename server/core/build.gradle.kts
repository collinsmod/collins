plugins {
    id("collins.java-conventions")
}

base.archivesName = "collins-server-core"

dependencies {
    api(project(":core:protocol"))
    compileOnly(libs.gson)
    testImplementation(libs.gson)
}
