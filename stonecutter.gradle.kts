// Stonecutter controller: the root project hosts the shared src/ tree and the per-node
// build script (build.gradle.kts). The version written below is the ACTIVE version - it
// decides the state of `//?` conditional comments in src/ when working from the IDE.
stonecutter active "26.3"

// Build the node tasks sequentially: each node compiles against its own Minecraft jar,
// and running eight Loom pipelines in parallel is memory hungry.
stonecutter tasks {
    order("buildAndCollect")
}
