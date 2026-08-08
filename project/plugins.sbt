resolvers += Resolver.defaultLocal
resolvers += Resolver.mavenLocal

resolvers += "SimpleModeling.org" at "https://www.simplemodeling.org/repository/maven"

addSbtPlugin("org.goldenport" % "sbt-cozy" % "0.1.20-SNAPSHOT")
