package com.yeah.modelpulse.data.resolve

import kotlin.math.abs

/**
 * v1.3 第 5.4 节：按厂商分组，基于强证据执行并查集（Union-Find）合并，
 * 优先复用已有别名表以保证 modelId 稳定；弱证据不自动合并，仅输出 [PendingMatch]。
 */
object IdentityResolver {

    private const val WEAK_JACCARD_THRESHOLD = 0.8
    private const val WEAK_TIME_WINDOW_MS = 45L * 24 * 60 * 60 * 1000

    fun resolve(
        observations: List<RawObservation>,
        existingAliases: List<ExistingAlias>,
        nowMs: Long,
    ): ResolutionResult {
        if (observations.isEmpty()) {
            return ResolutionResult(emptyList(), emptyList(), emptyMap(), emptyList())
        }

        val aliasByObsKey: Map<Pair<String, String>, ExistingAlias> =
            existingAliases.associateBy { it.source to it.rawId }

        // 第 1 步：解析每条观测的厂商与结构化键
        val parsedList = observations.map { raw ->
            val vendorId = ProviderAliasMap.normalize(raw.vendorHint)
            val parsed = ModelNameParser.parse(
                // OpenRouter/models.dev 的 rawId 信息密度最高；若 rawId 含斜杠/模型代号优先解析 rawId，否则用 rawName
                if (raw.source == SourceId.TIMELINE) raw.rawName else raw.rawId,
            )
            val overriddenKey = ManualOverrides.canonicalKey(vendorId, parsed.structuredKey)
            val adjustedParsed = if (overriddenKey != parsed.structuredKey) {
                parsed.copy(structuredKey = overriddenKey)
            } else {
                parsed
            }
            val canonicalParsedKey = raw.canonicalSlugHint?.takeIf { it.isNotBlank() }?.let { slug ->
                ManualOverrides.canonicalKey(vendorId, ModelNameParser.parse(slug).structuredKey)
            }
            ParsedObservation(
                raw = raw,
                vendorId = vendorId,
                parsed = adjustedParsed,
                canonicalParsedKey = canonicalParsedKey,
            )
        }

        val resolvedModels = mutableListOf<ResolvedModel>()
        val resolvedAliases = mutableListOf<ResolvedAlias>()
        val obsToModelId = mutableMapOf<Pair<String, String>, String>()
        val pendingMatches = mutableListOf<PendingMatch>()

        // 按厂商分组执行 Union-Find，避免跨厂商误合并
        val byVendor = parsedList.groupBy { it.vendorId }
        for ((vendorId, group) in byVendor) {
            val uf = UnionFind(group.size)
            val edgeOrigin = mutableMapOf<Int, String>()

            // 强证据 1：已有相同 modelId 的观测连边
            val byExistingModelId = mutableMapOf<String, Int>()
            // 强证据 2：HF 仓库 ID 相等
            val byHfRepo = mutableMapOf<String, Int>()
            // 强证据 3 & 4：structuredKey 或 canonicalParsedKey 相等
            val byKey = mutableMapOf<String, Int>()

            group.forEachIndexed { idx, obs ->
                val obsKey = obs.raw.source to obs.raw.rawId
                val existingAlias = aliasByObsKey[obsKey]
                existingAlias?.let { alias ->
                    val prev = byExistingModelId.putIfAbsent(alias.modelId, idx)
                    if (prev != null) uf.union(prev, idx)
                    edgeOrigin[idx] = alias.origin
                }

                // 用户手动拆分的观测不再参与自动规则连边，保持独立
                val isManuallySplit = existingAlias?.origin == AliasOrigin.MANUAL &&
                    existingAlias.modelId.contains("/split-")
                if (isManuallySplit) return@forEachIndexed

                val hf = obs.raw.hfRepoId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                if (hf != null) {
                    val prev = byHfRepo.putIfAbsent(hf, idx)
                    if (prev != null) {
                        uf.union(prev, idx)
                        edgeOrigin.putIfAbsent(idx, AliasOrigin.HF_LINK)
                    }
                }

                val key = obs.parsed.structuredKey
                if (key != "||") {
                    val prev = byKey.putIfAbsent(key, idx)
                    if (prev != null) {
                        uf.union(prev, idx)
                        edgeOrigin.putIfAbsent(idx, AliasOrigin.RULE)
                    }
                }

                val slugKey = obs.canonicalParsedKey
                if (slugKey != null && slugKey != "||") {
                    val prev = byKey.putIfAbsent(slugKey, idx)
                    if (prev != null) {
                        uf.union(prev, idx)
                        edgeOrigin.putIfAbsent(idx, AliasOrigin.SLUG_LINK)
                    }
                }
            }

            // 收集连通分量
            val components = group.indices.groupBy { uf.find(it) }.values.toList()
            val vendorModels = mutableListOf<Pair<ResolvedModel, ParsedObservation>>()

            for (indices in components) {
                val members = indices.map { group[it] }
                // 决定稳定的 modelId：优先沿用该分量中已有别名里 firstSeenAt 最早的 modelId
                val existingInComponent = members
                    .mapNotNull { aliasByObsKey[it.raw.source to it.raw.rawId] }
                    .distinctBy { it.modelId }
                    .sortedBy { it.modelFirstSeenAt }

                val representative = members.firstOrNull { it.parsed.structuredKey != "||" } ?: members.first()
                val stableId = existingInComponent.firstOrNull()?.modelId
                    ?: "$vendorId/${representative.parsed.structuredKey}"

                val fused = FieldFusion.fuse(
                    modelId = stableId,
                    vendorId = vendorId,
                    observations = members,
                    nowMs = nowMs,
                )
                resolvedModels += fused
                vendorModels += fused to representative

                indices.forEach { idx ->
                    val obs = group[idx]
                    val pair = obs.raw.source to obs.raw.rawId
                    obsToModelId[pair] = stableId
                    val origin = aliasByObsKey[pair]?.takeIf { it.modelId == stableId }?.origin
                        ?: edgeOrigin[idx]
                        ?: AliasOrigin.RULE
                    resolvedAliases += ResolvedAlias(
                        source = obs.raw.source,
                        rawId = obs.raw.rawId,
                        modelId = stableId,
                        origin = origin,
                    )
                }
            }

            // 弱证据检测：同厂商内不同分量，若 family Jaccard >= 0.8、版本和尺寸一致、时间相差 <= 45 天，
            // 且只有唯一候选，则记入 pendingMatches（不自动合并）。
            if (vendorId != ProviderAliasMap.OTHER_VENDOR_ID && vendorModels.size > 1) {
                detectWeakMatches(vendorId, vendorModels, pendingMatches)
            }
        }

        return ResolutionResult(
            models = resolvedModels.sortedByDescending { it.sortTimestamp },
            aliases = resolvedAliases,
            observationToModelId = obsToModelId,
            pendingMatches = pendingMatches,
        )
    }

    private fun detectWeakMatches(
        vendorId: String,
        vendorModels: List<Pair<ResolvedModel, ParsedObservation>>,
        out: MutableList<PendingMatch>,
    ) {
        val candidatesPerIdx = Array(vendorModels.size) { mutableListOf<Pair<Int, Double>>() }
        for (i in vendorModels.indices) {
            val (modelA, repA) = vendorModels[i]
            val wordsA = repA.parsed.familyWords
            if (wordsA.isEmpty()) continue
            for (j in i + 1 until vendorModels.size) {
                val (modelB, repB) = vendorModels[j]
                val wordsB = repB.parsed.familyWords
                if (wordsB.isEmpty()) continue
                if (repA.parsed.version != repB.parsed.version) continue
                if (repA.parsed.sizes != repB.parsed.sizes) continue
                if (abs(modelA.sortTimestamp - modelB.sortTimestamp) > WEAK_TIME_WINDOW_MS) continue

                val sim = jaccard(wordsA, wordsB)
                if (sim >= WEAK_JACCARD_THRESHOLD && sim < 1.0) {
                    candidatesPerIdx[i] += j to sim
                    candidatesPerIdx[j] += i to sim
                }
            }
        }
        val emitted = mutableSetOf<Pair<Int, Int>>()
        for (i in vendorModels.indices) {
            if (candidatesPerIdx[i].size != 1) continue
            val (j, sim) = candidatesPerIdx[i].first()
            if (candidatesPerIdx[j].size != 1) continue
            val key = minOf(i, j) to maxOf(i, j)
            if (emitted.add(key)) {
                val mA = vendorModels[key.first].first
                val mB = vendorModels[key.second].first
                out += PendingMatch(
                    vendorId = vendorId,
                    modelIdA = mA.id,
                    modelIdB = mB.id,
                    nameA = mA.displayName,
                    nameB = mB.displayName,
                    similarity = sim,
                )
            }
        }
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        val union = (a + b).size
        if (union == 0) return 0.0
        return a.intersect(b).size.toDouble() / union.toDouble()
    }

    private class UnionFind(size: Int) {
        private val parent = IntArray(size) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var cur = x
            while (parent[cur] != r) {
                val next = parent[cur]
                parent[cur] = r
                cur = next
            }
            return r
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
    }
}
