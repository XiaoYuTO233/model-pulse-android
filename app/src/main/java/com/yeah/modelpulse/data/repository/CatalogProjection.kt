package com.yeah.modelpulse.data.repository

import com.yeah.modelpulse.data.local.ModelAliasEntity
import com.yeah.modelpulse.data.local.ModelEntity
import com.yeah.modelpulse.data.local.SourceObservationEntity
import com.yeah.modelpulse.data.resolve.ArtifactKind
import com.yeah.modelpulse.data.resolve.BadgeCalculator
import com.yeah.modelpulse.data.resolve.ExistingAlias
import com.yeah.modelpulse.data.resolve.IdentityResolver
import com.yeah.modelpulse.data.resolve.ObservationRules
import com.yeah.modelpulse.data.resolve.PendingMatch
import com.yeah.modelpulse.data.resolve.PreviousModelSnapshot
import com.yeah.modelpulse.data.resolve.RawObservation
import com.yeah.modelpulse.data.resolve.SourceId

internal data class CatalogProjection(
    val models: List<ModelEntity>,
    val observations: List<SourceObservationEntity>,
    val aliases: List<ModelAliasEntity>,
    val obsoleteIds: Set<String>,
    val pendingMatches: List<PendingMatch>,
)

internal fun projectCatalog(
    stored: List<SourceObservationEntity>,
    previous: Map<String, ModelEntity>,
    aliases: List<ModelAliasEntity>,
    nowMs: Long,
    fetched: List<RawObservation> = emptyList(),
    firstSyncSources: Set<String> = emptySet(),
    calculateBadges: Boolean = false,
    preserveBadges: Boolean = false,
): CatalogProjection {
    val oldEvidence = stored.associateBy { it.source to it.rawId }
    val observations = oldEvidence.mapValuesTo(linkedMapOf()) { it.value.toRawObservation() }
    // 各源结果是增量观测。成功响应中暂缺的 ID 和失败源的历史均从本地补齐。
    val aliasesByKey = aliases.associateBy { it.source to it.rawId }.toMutableMap()
    val movedKeys = mutableSetOf<Pair<String, String>>()
    fetched.forEach { raw ->
        val key = raw.source to raw.rawId
        val old = oldEvidence[key]
        // 服务滚动别名改指不同规范型号时，保留已证实的旧型号观测与旧别名。
        val movedCanonicalId = old?.canonicalModelId?.takeIf {
            raw.canonicalModelId != null && !it.equals(raw.canonicalModelId, ignoreCase = true)
        }
        val priorTimelineKey = old?.structuredKey?.takeIf {
            raw.source == SourceId.TIMELINE && it != ObservationRules.parse(raw).structuredKey &&
                old.rawName != raw.rawName
        }
        if (old != null && (movedCanonicalId != null || priorTimelineKey != null)) {
            val archivedRawId = "${old.rawId}#previous=${movedCanonicalId ?: priorTimelineKey}"
            val archivedKey = old.source to archivedRawId
            observations.putIfAbsent(archivedKey, old.toRawObservation().copy(rawId = archivedRawId))
            aliasesByKey.remove(key)?.let { alias ->
                aliasesByKey.putIfAbsent(archivedKey, alias.copy(rawId = archivedRawId))
            }
            movedKeys += key
        }
        val preserveClassification = raw.source == SourceId.HF &&
            old?.artifactKind in setOf(ArtifactKind.DRAFT, ArtifactKind.QUANTIZED, ArtifactKind.ADAPTER,
                ArtifactKind.DERIVATIVE, ArtifactKind.BUNDLED_ACCELERATION) && raw.artifactKind == ArtifactKind.MODEL
        observations[key] = raw.copy(
            firstSeenAt = old?.firstSeenAt?.takeUnless { key in movedKeys } ?: nowMs,
            lastSeenAt = nowMs,
            canonicalModelId = raw.canonicalModelId ?: old?.canonicalModelId,
            artifactKind = if (preserveClassification) old?.artifactKind else raw.artifactKind,
            artifactEvidence = if (preserveClassification) old?.artifactEvidence else raw.artifactEvidence ?: old?.artifactEvidence,
        )
    }

    val effectiveAliases = aliasesByKey.values
    val existingAliases = effectiveAliases.map {
        ExistingAlias(it.source, it.rawId, it.modelId, it.origin, previous[it.modelId]?.firstSeenAt ?: nowMs)
    }
    val resolution = IdentityResolver.resolve(observations.values.toList(), existingAliases, nowMs)
    val links = resolution.observationToModelId
    val activeIds = resolution.models.mapTo(hashSetOf()) { it.id }
    val oldIdByKey = effectiveAliases.associate { (it.source to it.rawId) to it.modelId }.toMutableMap()
    stored.forEach { obs ->
        val key = obs.source to obs.rawId
        if (key !in movedKeys) obs.modelId?.let { oldIdByKey.putIfAbsent(key, it) }
    }
    val replacements = oldIdByKey.entries.groupBy({ it.value }, { it.key }).mapValues { (_, keys) ->
        keys.mapNotNull(links::get).toSet()
    }
    val redirects = replacements.mapNotNull { (old, targets) ->
        if (old in activeIds) null else targets.singleOrNull()?.let { old to it }
    }.toMap()
    // 旧分组对应多个新型号时保留原来的收藏，等待用户确认归属。
    val superseded = replacements.filter { (old, targets) ->
        old !in activeIds && targets.isNotEmpty() && (targets.size == 1 || previous[old]?.isStarred != true)
    }.keys
    val inheritedByTarget = redirects.entries.groupBy({ it.value }, { previous[it.key] })
    val membersByModel = links.entries.groupBy({ it.value }, { it.key })
    val previouslySeenHfOrgs = stored.filter { it.source == SourceId.HF && it.artifactKind == ArtifactKind.MODEL }
        .mapTo(hashSetOf()) { it.rawId.substringBefore('/').lowercase() }
    val previousSnapshots = previous.mapValues { (_, model) ->
        PreviousModelSnapshot(model.id, model.releaseStage, model.latestSnapshotTag, model.latestSnapshotAt)
    }
    val models = resolution.models.map { model ->
        val direct = previous[model.id]
        val history = listOfNotNull(direct) + inheritedByTarget[model.id].orEmpty().filterNotNull()
            .sortedBy { it.firstSeenAt }
        val members = membersByModel[model.id].orEmpty().mapNotNull(observations::get)
        val knownIdentity = members.any { (it.source to it.rawId) in oldIdByKey || (it.source to it.rawId) in oldEvidence }
        val relevantChange = members.any { obs ->
            val key = obs.source to obs.rawId
            val old = oldEvidence[key]
            val parsed = ObservationRules.parse(obs)
            val stableSource = obs.source !in firstSyncSources &&
                (obs.source != SourceId.HF || obs.rawId.substringBefore('/').lowercase() in previouslySeenHfOrgs)
            val releaseSource = when (obs.source) {
                SourceId.MODELS_DEV -> ObservationRules.isFirstParty(obs, model.vendorId) &&
                    (old == null || old.canonicalModelId == obs.canonicalModelId)
                SourceId.TIMELINE -> obs.isVerified
                SourceId.OPENROUTER -> !parsed.isVariantSuffix
                else -> true
            }
            stableSource && releaseSource && ObservationRules.artifact(obs) == ArtifactKind.MODEL &&
                (old == null || old.snapshotTag != parsed.snapshotTag || old.releaseStage != parsed.releaseStage)
        }
        val badge = when {
            calculateBadges && relevantChange && direct?.vendorId.let { it == null || it == model.vendorId } &&
                (direct != null || !knownIdentity) -> BadgeCalculator.computeBadge(
                    model, false, firstSyncSources, previousSnapshots, nowMs,
                )
            preserveBadges && direct?.vendorId == model.vendorId -> direct.badge
            else -> null
        }

        ModelEntity(
            id = model.id,
            vendorId = model.vendorId,
            displayName = model.displayName,
            family = model.family,
            modality = model.modality,
            isOpenWeight = model.isOpenWeight,
            releaseStage = model.releaseStage,
            announcedAt = model.announcedAt,
            apiAvailableAt = model.apiAvailableAt,
            weightsReleasedAt = model.weightsReleasedAt,
            datePrecision = model.datePrecision,
            sortTimestamp = model.sortTimestamp,
            latestSnapshotTag = model.latestSnapshotTag,
            latestSnapshotAt = model.latestSnapshotAt,
            contextLength = model.contextLength,
            inputPricePerM = model.inputPricePerM,
            outputPricePerM = model.outputPricePerM,
            capabilities = model.capabilities.sorted().joinToString(","),
            sources = model.sources.joinToString(","),
            sourceUrl = model.sourceUrl,
            aiSummaryZh = history.firstNotNullOfOrNull { it.aiSummaryZh },
            firstSeenAt = minOf(model.firstSeenAt, history.minOfOrNull { it.firstSeenAt } ?: model.firstSeenAt),
            badge = badge,
            isStarred = history.any { it.isStarred },
            hasReleaseEvidence = model.hasReleaseEvidence,
            pricingService = model.pricingService,
        )
    }

    val archivedIds = observations.filter { (key, raw) ->
        key !in links && ObservationRules.artifact(raw) != ArtifactKind.MODEL
    }.keys.mapNotNull(oldIdByKey::get).toSet()
    val legacyArtifacts = aliases.filter { it.source == SourceId.HF }.filter {
        ObservationRules.classifyHf(it.rawId, null, emptySet(), emptySet()) != ArtifactKind.MODEL
    }.mapTo(hashSetOf()) { it.modelId }
    val retained = previous.values.filter { it.id !in activeIds && it.id !in superseded }.map { old ->
        val excluded = old.id in archivedIds || old.id in legacyArtifacts || replacements[old.id].orEmpty().isNotEmpty()
        old.copy(isCatalogVisible = old.isCatalogVisible && !excluded, badge = null)
    }
    val retainedIds = retained.mapTo(hashSetOf()) { it.id }

    return CatalogProjection(
        models = models + retained,
        observations = observations.map { (key, raw) ->
            val archivedId = oldIdByKey[key]?.takeIf { key !in links && it in retainedIds }
            raw.toEntity(links[key] ?: archivedId)
        },
        aliases = effectiveAliases.mapNotNull { alias ->
            if ((alias.source to alias.rawId) in links) null else redirects[alias.modelId]?.let {
                alias.copy(modelId = it)
            }
        } + resolution.aliases.map { ModelAliasEntity(it.source, it.rawId, it.modelId, it.origin) },
        obsoleteIds = superseded,
        pendingMatches = resolution.pendingMatches,
    )
}

private fun RawObservation.toEntity(modelId: String?): SourceObservationEntity {
    val parsed = ObservationRules.parse(this)
    return SourceObservationEntity(
        source = source,
        rawId = rawId,
        vendorId = ObservationRules.vendor(this),
        rawName = rawName,
        canonicalSlugHint = canonicalSlugHint,
        familyHint = familyHint,
        structuredKey = parsed.structuredKey,
        snapshotTag = parsed.snapshotTag,
        releaseStage = parsed.releaseStage,
        hfRepoId = hfRepoId,
        announcedAt = announcedAt,
        apiAvailableAt = apiAvailableAt,
        weightsReleasedAt = weightsReleasedAt,
        datePrecision = datePrecision,
        contextLength = contextLength,
        inputPricePerM = inputPricePerM,
        outputPricePerM = outputPricePerM,
        capabilities = capabilities.sorted().joinToString(","),
        modality = modality,
        isOpenWeight = isOpenWeight,
        sourceUrl = sourceUrl,
        description = description,
        isVerified = isVerified,
        payloadHash = payloadHash,
        modelId = modelId,
        firstSeenAt = firstSeenAt,
        lastSeenAt = lastSeenAt,
        canonicalModelId = canonicalModelId,
        artifactKind = ObservationRules.artifact(this),
        artifactEvidence = artifactEvidence,
    )
}

private fun SourceObservationEntity.toRawObservation() = RawObservation(
    source = source,
    rawId = rawId,
    vendorHint = vendorId,
    rawName = rawName,
    canonicalSlugHint = canonicalSlugHint,
    familyHint = familyHint,
    hfRepoId = hfRepoId,
    announcedAt = announcedAt,
    apiAvailableAt = apiAvailableAt,
    weightsReleasedAt = weightsReleasedAt,
    datePrecision = datePrecision,
    contextLength = contextLength,
    inputPricePerM = inputPricePerM,
    outputPricePerM = outputPricePerM,
    capabilities = capabilities.split(',').filter(String::isNotBlank).toSet(),
    modality = modality,
    isOpenWeight = isOpenWeight,
    sourceUrl = sourceUrl,
    description = description,
    isVerified = isVerified,
    payloadHash = payloadHash,
    firstSeenAt = firstSeenAt,
    lastSeenAt = lastSeenAt,
    canonicalModelId = canonicalModelId,
    artifactKind = artifactKind,
    artifactEvidence = artifactEvidence,
)
