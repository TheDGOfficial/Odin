package com.odtheking.odin.features.impl.dungeon.puzzlesolvers

import com.odtheking.odin.OdinMod.mc
import com.odtheking.odin.events.BlockInteractEvent
import com.odtheking.odin.events.RenderExtractEvent
import com.odtheking.odin.events.RoomEnterEvent
import com.odtheking.odin.utils.Color
import com.odtheking.odin.utils.handlers.schedule
import com.odtheking.odin.utils.render.drawFilledBox
import com.odtheking.odin.utils.render.drawWireFrameBox
import com.odtheking.odin.utils.skyblock.dungeon.DungeonUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.item.MapItem
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB

object TicTacToeSolver {
    private var active = false
    private var rotation = 0
    @Volatile private var safeMoves = emptyList<BlockPos>()
    @Volatile private var losingMoves = emptyList<BlockPos>()
    @Volatile private var aiMoves = emptyList<BlockPos>()
    @Volatile private var nextMoves = emptyList<BlockPos>()
    @Volatile private var solvePending = false
    @Volatile private var boardReady = false
    @Volatile private var awaitingBoardUpdate = false
    @Volatile private var simpleMode = false
    private var solveGeneration = 0

    fun onRoomEnter(event: RoomEnterEvent) {
        active = event.room?.name == "Tic Tac Toe"
        if (active) {
            rotation = event.room?.rotation?.let { when (it.name) { "SOUTH" -> 0; "WEST" -> 90; "NORTH" -> 180; else -> 270 } } ?: 0
            boardReady = false
            awaitingBoardUpdate = false
            requestSolve()
        } else reset()
    }

    fun onInteract(event: BlockInteractEvent, preventMissClick: Boolean) {
        if (!active || !preventMissClick || DungeonUtils.currentRoomName != "Tic Tac Toe" || mc.level?.getBlockState(event.pos)?.block != Blocks.STONE_BUTTON) return
        if (!boardReady || safeMoves.isEmpty()) return
        if (awaitingBoardUpdate) { event.cancel(); return }
        if (event.pos !in safeMoves) { event.cancel(); return }
        awaitingBoardUpdate = true
    }

    fun requestSolve() {
        if (!active || solvePending) return
        solvePending = true
        val generation = ++solveGeneration
        schedule(3) {
            if (generation != solveGeneration) return@schedule
            solvePending = false
            if (active) solveNow()
        }
    }

    private fun solveNow() {
        if (!active) return
        val level = mc.level ?: return
        val room = DungeonUtils.currentRoom?.takeIf { it.name == "Tic Tac Toe" } ?: return
        val center = room.getRealCoords(BlockPos(15, 69, 15))
        val frames = level.getEntitiesOfClass(ItemFrame::class.java, AABB(center.x - 9.0, 65.0, center.z - 9.0, center.x + 9.0, 73.0, center.z + 9.0)).filter { it.item.item is MapItem && it.item.has(DataComponents.MAP_ID) }
        if (frames.isEmpty()) return

        val board = CharArray(9)
        var anchor: BlockPos? = null
        var sign = 1
        var alongZ = false
        for (frame in frames) {
            val id = frame.item.get(DataComponents.MAP_ID) ?: return
            val pixel = level.getMapData(id)?.colors?.getOrNull(8256)?.toInt()?.and(255) ?: return
            sign = if (frame.direction == net.minecraft.core.Direction.SOUTH || frame.direction == net.minecraft.core.Direction.WEST) -1 else 1
            alongZ = frame.x % 0.5 != 0.0
            val framePos = frame.blockPosition()
            val rowPos = (2 downTo 0).map { i -> if (alongZ) framePos.offset(0, 0, i * sign) else framePos.offset(i * sign, 0, 0) }.firstOrNull { level.getBlockState(it).block == Blocks.STONE_BUTTON || level.getBlockState(it).isAir } ?: return
            anchor = rowPos
            val row = if (alongZ) (rowPos.z - framePos.z) / sign else (rowPos.x - framePos.x) / sign
            val column = (72 - frame.y.toInt()).takeIf { it in 0..2 } ?: return
            val index = column * 3 + row
            if (board[index] != '\u0000') return
            board[index] = when (pixel) {
                114 -> 'X'
                33 -> 'O'
                else -> return
            }
        }

        val buttonAnchor = anchor ?: return
        if (Ttt.hasWon(board, 'X')) {
            safeMoves = emptyList()
            losingMoves = board.indices.filter { board[it] == '\u0000' }.map { toPos(it, buttonAnchor, alongZ, sign) }
            aiMoves = emptyList()
            nextMoves = emptyList()
            boardReady = true
            awaitingBoardUpdate = false
            return
        }
        if (frames.size >= 8 || Ttt.hasWon(board, 'O')) { clearBoard(); return }
        if (frames.size % 2 == 0) return

        val scores = Ttt.scoreMoves(board, 'O', 'X')
        val safeIndices = scores.filterValues { it >= 0.0 }.keys.sorted()
        val losingIndices = scores.filterValues { it < 0.0 }.keys.sorted()
        val newSafeMoves = safeIndices.map { toPos(it, buttonAnchor, alongZ, sign) }
        val newLosingMoves = losingIndices.map { toPos(it, buttonAnchor, alongZ, sign) }
        val newAiMoves = mutableListOf<BlockPos>()
        val newNextMoves = mutableListOf<BlockPos>()

        if (safeIndices.isNotEmpty()) {
            val branches = if (simpleMode) safeIndices.take(1) else safeIndices
            for (move in branches) {
                val afterPlayer = board.copyOf().also { it[move] = 'O' }
                val aiScores = Ttt.scoreMoves(afterPlayer, 'X', 'O')
                val bestAiScore = aiScores.values.maxOrNull() ?: continue
                aiScores.filterValues { it >= bestAiScore - 0.0001 }.keys.sorted().forEach { aiMove ->
                    newAiMoves.add(toPos(aiMove, buttonAnchor, alongZ, sign))
                    val afterAi = afterPlayer.copyOf().also { it[aiMove] = 'X' }
                    Ttt.scoreMoves(afterAi, 'O', 'X').filterValues { it >= 0.0 }.keys.sorted()
                        .map { toPos(it, buttonAnchor, alongZ, sign) }
                        .filter { it !in newNextMoves }.forEach(newNextMoves::add)
                }
            }
        }

        safeMoves = newSafeMoves
        losingMoves = newLosingMoves
        aiMoves = newAiMoves.distinct()
        nextMoves = newNextMoves
        boardReady = true
        awaitingBoardUpdate = false
    }

    fun onRenderWorld(event: RenderExtractEvent, safeColor: Color, losingColor: Color, prediction: Boolean, aiColor: Color, nextColor: Color, simpleMode: Boolean) {
        if (this.simpleMode != simpleMode) { this.simpleMode = simpleMode; requestSolve() }
        if (!active || !boardReady || DungeonUtils.currentRoomName != "Tic Tac Toe") return
        (if (this.simpleMode) safeMoves.take(1) else safeMoves).forEach { drawButton(event, it, safeColor) }
        losingMoves.forEach { drawButton(event, it, losingColor) }
        if (prediction) {
            aiMoves.forEach { drawPrediction(event, it, aiColor) }
            nextMoves.forEach { drawPrediction(event, it, nextColor) }
        }
    }

    private fun drawButton(event: RenderExtractEvent, pos: BlockPos, color: Color) {
        if (mc.level?.getBlockState(pos)?.block != Blocks.STONE_BUTTON) return
        event.drawFilledBox(buttonBox(pos), color, false)
    }

    private fun drawPrediction(event: RenderExtractEvent, pos: BlockPos, color: Color) {
        if (mc.level?.getBlockState(pos)?.block != Blocks.STONE_BUTTON) return
        event.drawWireFrameBox(buttonBox(pos).inflate(.005, .015, .005), color, 1.5f, false)
    }

    private fun buttonBox(pos: BlockPos): AABB {
        val (minX, minZ, maxX, maxZ) = when (rotation) {
            0 -> listOf(pos.x.toDouble(), pos.z + .3, pos.x + .2, pos.z + .7)
            90 -> listOf(pos.x + .3, pos.z.toDouble(), pos.x + .7, pos.z + .2)
            180 -> listOf(pos.x + .8, pos.z + .3, pos.x + 1.0, pos.z + .7)
            else -> listOf(pos.x + .3, pos.z + .8, pos.x + .7, pos.z + 1.0)
        }
        return AABB(minX, pos.y + .37, minZ, maxX, pos.y + .63, maxZ)
    }

    private fun toPos(index: Int, anchor: BlockPos, alongZ: Boolean, sign: Int): BlockPos {
        val row = index % 3; val column = index / 3
        return BlockPos(anchor.x - if (alongZ) 0 else sign * row, 72 - column, anchor.z - if (alongZ) sign * row else 0)
    }

    private fun clearBoard() {
        safeMoves = emptyList(); losingMoves = emptyList(); aiMoves = emptyList(); nextMoves = emptyList(); boardReady = false; awaitingBoardUpdate = false
    }

    fun reset() {
        active = false; solveGeneration++; solvePending = false; clearBoard()
    }

    private object Ttt {
        private val wins = arrayOf(intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8), intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8), intArrayOf(0, 4, 8), intArrayOf(6, 4, 2))

        fun hasWon(board: CharArray, mark: Char) = wins.any { board[it[0]] == mark && board[it[1]] == mark && board[it[2]] == mark }

        fun scoreMoves(board: CharArray, player: Char, opponent: Char): Map<Int, Double> {
            if (hasWon(board, player) || hasWon(board, opponent)) return emptyMap()
            return board.indices.filter { board[it] == '\u0000' }.associateWith { index ->
                minimax(board.copyOf().also { it[index] = player }, player, opponent, false, 1)
            }
        }

        private fun minimax(board: CharArray, ai: Char, opponent: Char, maximizing: Boolean, depth: Int): Double {
            val moves = board.indices.filter { board[it] == '\u0000' }
            if (hasWon(board, if (maximizing) opponent else ai)) return if (maximizing) -1.0 / depth else 1.0 / depth
            if (moves.isEmpty()) return 0.0
            return if (maximizing) moves.maxOf { minimax(board.copyOf().also { copy -> copy[it] = ai }, ai, opponent, false, depth + 1) }
            else moves.minOf { minimax(board.copyOf().also { copy -> copy[it] = opponent }, ai, opponent, true, depth + 1) }
        }
    }
}
