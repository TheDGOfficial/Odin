package com.odtheking.odin.features.impl.dungeon.puzzlesolvers

import com.odtheking.odin.OdinMod.mc
import com.odtheking.odin.events.RenderExtractEvent
import com.odtheking.odin.events.RoomEnterEvent
import com.odtheking.odin.features.impl.dungeon.map.tile.DungeonRoom
import com.odtheking.odin.utils.Color
import com.odtheking.odin.utils.render.drawLine
import com.odtheking.odin.utils.skyblock.dungeon.DungeonUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

object IcePathSolver {
    private data class GridPos(val x: Int, val z: Int)
    private data class Segment(val start: Vec3, val end: Vec3)
    private var active = false
    private var center: BlockPos? = null
    private var room: DungeonRoom? = null
    private var grid = Array(19) { IntArray(19) }
    private var fish: Silverfish? = null
    private var lastPos: GridPos? = null
    private val solution = ArrayDeque<Segment>()
    private const val OFFSET = -8

    fun onRoomEnter(event: RoomEnterEvent) {
        val room = event.room
        active = room?.name == "Ice Path"
        if (!active) { reset(); return }
        val currentRoom = room ?: return
        this.room = currentRoom
        val origin = currentRoom.getRealCoords(BlockPos(15, 67, 15))
        center = origin
        grid = buildGrid(currentRoom)
    }

    fun onTick() {
        if (!active) return
        val origin = center ?: return
        var currentFish = fish
        if (currentFish == null || currentFish.isRemoved) {
            val box = net.minecraft.world.phys.AABB(origin.x - 10.0, 66.0, origin.z - 10.0, origin.x + 10.0, 70.0, origin.z + 10.0)
            fish = mc.level?.getEntitiesOfClass(Silverfish::class.java, box)?.firstOrNull() ?: return
            currentFish = fish
        }
        val pos = gridPos(currentFish!!.blockPosition(), room ?: return) ?: return
        solution.firstOrNull()?.let { segment ->
            if (abs(currentFish.x - segment.end.x) + abs(currentFish.z - segment.end.z) <= .8) solution.removeFirst()
            else if (isOnSegment(currentFish.x, currentFish.z, segment)) { lastPos = pos; return }
        }
        if (pos == lastPos && solution.isNotEmpty()) return
        lastPos = pos
        val path = solve(pos)
        solution.clear()
        if (path.size < 2) return
        val currentRoom = room ?: return
        path.zipWithNext().forEach { (a, b) -> solution.addLast(Segment(point(a, currentRoom), point(b, currentRoom))) }
    }

    fun onRenderWorld(event: RenderExtractEvent, firstColor: Color, color: Color) {
        if (!active || fish?.isRemoved != false || solution.isEmpty() || DungeonUtils.currentRoomName != "Ice Path") return
        solution.forEachIndexed { index, line -> event.drawLine(listOf(line.start, line.end), if (index == 0) firstColor else color, depth = true, thickness = 5f) }
    }

    private fun isOnSegment(x: Double, z: Double, segment: Segment): Boolean = if (segment.start.x == segment.end.x)
        abs(x - segment.start.x) <= .35 && z in minOf(segment.start.z, segment.end.z) - .35..maxOf(segment.start.z, segment.end.z) + .35
    else abs(z - segment.start.z) <= .35 && x in minOf(segment.start.x, segment.end.x) - .35..maxOf(segment.start.x, segment.end.x) + .35

    private fun world(pos: GridPos, room: DungeonRoom, y: Int) = room.getRealCoords(BlockPos(15 + OFFSET + pos.x, y, 15 + OFFSET + pos.z))
    private fun buildGrid(room: DungeonRoom) = Array(19) { z -> IntArray(19) { x ->
        if (mc.level?.getBlockState(world(GridPos(x, z), room, 67))?.isAir == true) 0 else 1
    } }
    private fun gridPos(pos: BlockPos, room: DungeonRoom): GridPos? {
        val rel = room.getRelativeCoords(pos)
        val x = rel.x - (15 + OFFSET); val z = rel.z - (15 + OFFSET)
        return if (x in 0..18 && z in 0..18) GridPos(x, z) else null
    }
    private fun point(p: GridPos, room: DungeonRoom): Vec3 { val w = world(p, room, 66); return Vec3(w.x + .5, 67.5, w.z + .5) }

    private fun solve(start: GridPos): List<GridPos> {
        grid = buildGrid(room ?: return emptyList())
        val queue = ArrayDeque<GridPos>(); val parent = Array(19) { arrayOfNulls<GridPos>(19) }
        queue.add(start); parent[start.z][start.x] = start
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (dir in Direction.Plane.HORIZONTAL) {
                var steps = 1
                while (true) {
                    val x = current.x + dir.stepX * steps; val z = current.z + dir.stepZ * steps
                    if (x !in 0..18 || z !in 0..18 || grid[z][x] == 1) break
                    steps++
                }
                if (--steps == 0) continue
                val next = GridPos(current.x + dir.stepX * steps, current.z + dir.stepZ * steps)
                if (parent[next.z][next.x] != null) continue
                parent[next.z][next.x] = current; queue.addLast(next)
                if (next == GridPos(7, 18)) {
                    val path = ArrayDeque<GridPos>(); var p: GridPos? = next
                    while (p != null && p != start) { path.addFirst(p); p = parent[p.z][p.x] }
                    path.addFirst(start); return path.toList()
                }
            }
        }
        return emptyList()
    }

    fun reset() { active = false; center = null; room = null; fish = null; lastPos = null; solution.clear() }
}
