package io.viewer360.model

/** The only changes to bindings are the low byte (component) and new rows for split geometry. */
data class TrunkRepair(
    val model: Bin360Model,
    val hinge: Vec3,
    val splits: Int,
    val attachments: Int,
    val addedAxis: Boolean,
)

private fun SceneMesh.movingCode(): Int = when (val code = componentCode) {
    3, 5 -> 97                         // dglass
    11, 12 -> 102                      // dbodymeth
    13 -> 103                          // dbodypla
    14 -> 98                           // dsign
    18 -> if (surface.lamp == Lamp.BRAKE) 100 else 99
    21, 33 -> 93                       // dchimbl
    22, 34 -> 94                       // dchimbr
    24 -> 100                          // dchimob
    28 -> 101                          // dbulbs
    35 -> 96                           // dlighto
    189 -> 193                         // dsticker
    191 -> 199                         // dstyle
    214 -> 95                          // dchimp
    216 -> 217                         // dbulbp
    else -> error("No trunk lid binding for code $code")
}

/** A cut can push a mesh over the BIN's u16 limit. Never split inside a triangle. */
private fun Model360Mesh.chunks(): List<Model360Mesh> {
    if (vertices.size <= 0xffff && indices.size <= 0xffff) return listOf(this)
    return indices.indices.step(0xffff).map { start ->
        val remap = mutableMapOf<Int, Int>()
        val local = mutableListOf<Model360Vertex>()
        val ids = IntArray(minOf(indices.size - start, 0xffff)) { i ->
            val old = indices[start + i]
            remap.getOrPut(old) {
                local.add(vertices[old])
                local.lastIndex
            }
        }
        Model360Mesh(bindingIndex, local, ids)
    }
}

/**
 * Use the same lid estimate as the viewport. Keep authored groups, hidden helpers, material
 * references and the original mesh slots. New sections go at the end of both tables.
 * A null result means the file has no usable separate lid.
 */
fun Bin360Model.repairTrunk(): TrunkRepair? {
    require(bindings.size == meshes.size && meshes.indices.all { meshes[it].bindingIndex == it }) {
        "Invalid BIN binding order"
    }
    val active = nodes.active('V')
    fun attached(code: Int) = code != 16 && roleFor(code) == PartRole.TRUNK
    if (active != null && bindings.any { attached(it.first and 255) }) {
        return TrunkRepair(this, active.boundsMin, 0, 0, false)
    }
    // A hand-authored pivot alone may still be missing its lamp attachments.
    val source = if (active == null) this else copy(nodes = nodes.filterNot { it.marker == 'V'.code })
    val scene = source.toScene()
    if (scene.withoutTrunkEstimate == null) return null
    val hinge = active?.boundsMin ?: scene.nodes.single { it.role == PartRole.TRUNK }.pivot
    val fixedNodes = nodes.toMutableList()
    if (active == null) {
        val slot = nodes.indexOfFirst { it.marker == 'V'.code }
        val payload = if (slot < 0) 1 else nodes[slot].payload or 1
        val axis = Model360NodeRecord('V'.code, payload, hinge, hinge + Vec3(1f, 0f, 0f))
        if (slot >= 0) fixedNodes[slot] = axis else fixedNodes.add(axis)
    }
    val outMeshes = meshes.toMutableList()
    val outBindings = bindings.toMutableList()
    var splits = 0
    var attachments = 0
    for ((index, group) in scene.meshes.groupBy { it.mesh.bindingIndex }) {
        val moving = group.singleOrNull { it.role == PartRole.TRUNK } ?: continue
        val original = bindings[index]
        val code = original.first and 255
        if (roleFor(code) == PartRole.TRUNK) continue
        val attached = original.copy(first = (original.first and 0xff00) or moving.movingCode())
        attachments++
        if (group.size == 1) {
            outBindings[index] = attached
            continue
        }
        splits++
        val fixed = group.single { it.role != PartRole.TRUNK }.mesh.chunks()
        outMeshes[index] = fixed.first()
        fun append(mesh: Model360Mesh, binding: Model360Binding) {
            outMeshes.add(mesh.copy(bindingIndex = outMeshes.size))
            outBindings.add(binding)
        }
        fixed.drop(1).forEach { append(it, original) }
        moving.mesh.chunks().forEach { append(it, attached) }
    }
    require(outMeshes.size <= 255 && fixedNodes.size <= 255) {
        "The BIN exceeds the limit of 255 meshes or nodes. The original model is unchanged."
    }
    val model = copy(header = header.copy(nodeOrMeshCount = fixedNodes.size),
        nodes = fixedNodes, meshes = outMeshes, bindings = outBindings)
    return TrunkRepair(model, hinge, splits, attachments, active == null)
}
