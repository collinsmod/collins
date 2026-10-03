plugins {
    id("collins.java-conventions")
}

base.archivesName = "collins-protocol"

dependencies {
    api(project(":core:domain"))
}
