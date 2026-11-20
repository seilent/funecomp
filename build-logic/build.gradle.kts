plugins {
    `kotlin-dsl`
}

gradlePlugin {
    plugins {
        create("gen") {
            id = "funecomp.gen"
            implementationClass = "net.seilent.funecomp.logic.GenPlugin"
        }
        create("simtok") {
            id = "funecomp.simtok"
            implementationClass = "net.seilent.funecomp.logic.SimTokPlugin"
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
