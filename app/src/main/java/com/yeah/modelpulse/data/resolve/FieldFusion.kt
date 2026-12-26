package com.yeah.modelpulse.data.resolve

/**
 * v1.3 第 5.5 节：多源字段融合与合理性校验。
 */
object FieldFusion {
    // 2018-01-01T00:00:00Z
    private const val MIN_VALID_TIMESTAMP_MS = 1_514_764_800_000L
    private const val MAX_FUTURE_SKEW_MS = 24L * 60 * 60 * 1000

    fun fuse(
        modelId: String,
        vendorId: String,
        observations: List<ParsedObservation>,
        nowMs: Long,
    ): ResolvedModel {
        val bySource = observations.groupBy { it.raw.source }
        val modelsDev = bySource[SourceId.MODELS_DEV].orEmpty()
        val officialServices = modelsDev.filter { ObservationRules.isFirstParty(it.raw, vendorId) }
        val hostedServices = modelsDev - officialServices.toSet()
        val openRouter = bySource[SourceId.OPENROUTER].orEmpty()
        val defaultRouter = openRouter.filter { !it.parsed.isVariantSuffix }
        val timeline = bySource[SourceId.TIMELINE].orEmpty()
        val hf = bySource[SourceId.HF].orEmpty()

        // displayName：models.dev > OpenRouter(去 Vendor: 前缀) > Timeline > HF
        val displayName = officialServices.firstNotNullOfOrNull { it.raw.rawName.cleanDisplayName() }
            ?: openRouter.firstNotNullOfOrNull { it.raw.rawName.stripVendorPrefix().cleanDisplayName() }
            ?: timeline.firstNotNullOfOrNull { it.raw.rawName.cleanDisplayName() }
            ?: hf.firstNotNullOfOrNull { it.raw.rawName.substringAfterLast('/').cleanDisplayName() }
            ?: hostedServices.firstNotNullOfOrNull { it.raw.rawName.cleanDisplayName() }
            ?: observations.first().raw.rawId

        val family = (officialServices + hostedServices).firstNotNullOfOrNull { it.raw.familyHint?.takeIf(String::isNotBlank) }

        fun validTs(ts: Long?): Long? =
            ts?.takeIf { it in MIN_VALID_TIMESTAMP_MS..(nowMs + MAX_FUTURE_SKEW_MS) }

        val announcedPair = timeline.filter { it.raw.isVerified }.mapNotNull { obs ->
            validTs(obs.raw.announcedAt)?.let { it to obs.raw.datePrecision }
        }.minByOrNull { it.first }
        val firstPartyDate = officialServices.mapNotNull { obs ->
            validTs(obs.raw.announcedAt)?.let { it to obs.raw.datePrecision }
        }.minByOrNull { it.first }

        // 平台上架时间单列在来源证据；此字段只记录官方 API 事件。
        val apiPair = timeline.filter { it.raw.isVerified }.mapNotNull { obs ->
            validTs(obs.raw.apiAvailableAt)?.let { it to obs.raw.datePrecision }
        }.minByOrNull { it.first }

        // weightsReleasedAt：Timeline weight_release_date > HF createdAt
        val weightsPair: Pair<Long, String>? =
            timeline.filter { it.raw.isVerified }.mapNotNull { obs ->
                validTs(obs.raw.weightsReleasedAt)?.let { it to obs.raw.datePrecision }
            }.minByOrNull { it.first } ?: hf.mapNotNull { obs ->
                validTs(obs.raw.weightsReleasedAt)?.let { it to obs.raw.datePrecision }
            }.minByOrNull { it.first }

        val firstSeenAt = observations.mapNotNull { it.raw.firstSeenAt.takeIf { ts -> ts > 0L } }
            .minOrNull() ?: nowMs

        // sortTimestamp = 最早的有效公开时间；全部为空时回退到 firstSeenAt
        val earliestPublic = listOfNotNull(announcedPair, firstPartyDate, apiPair, weightsPair).minByOrNull { it.first }
        val sortTimestamp = earliestPublic?.first ?: firstSeenAt
        val datePrecision = earliestPublic?.second ?: DatePrecision.SECOND

        // 成对选取一个服务的价格；免费/扩展路由与托管版本保留在来源证据中。
        val offerOrder = compareByDescending<ParsedObservation> { it.raw.lastSeenAt }.thenByDescending {
            it.raw.apiAvailableAt ?: it.raw.announcedAt ?: 0L
        }.thenBy { it.raw.rawId }
        val serviceRows = officialServices.sortedWith(offerOrder) + defaultRouter.sortedWith(offerOrder) +
            hostedServices.sortedWith(offerOrder)
        val priceRow = serviceRows.firstOrNull {
            validPrice(it.raw.inputPricePerM) != null && validPrice(it.raw.outputPricePerM) != null
        } ?: serviceRows.firstOrNull {
            validPrice(it.raw.inputPricePerM) != null || validPrice(it.raw.outputPricePerM) != null
        }
        val contextLength = serviceRows.firstNotNullOfOrNull { it.raw.contextLength?.takeIf { c -> c > 0 } }
        val inputPrice = validPrice(priceRow?.raw?.inputPricePerM)
        val outputPrice = validPrice(priceRow?.raw?.outputPricePerM)

        // 开源状态：任一为真或存在 HF 仓库即为真
        val isOpenWeight = observations.any {
            it.raw.isOpenWeight == true || it.raw.source == SourceId.HF ||
                (it.raw.hfRepoId != null && ObservationRules.vendorForHf(it.raw.hfRepoId) == vendorId &&
                    vendorId != ProviderAliasMap.OTHER_VENDOR_ID)
        }

        // 模态：优先非 LLM 的具体模态，否则 LLM
        val modality = observations.mapNotNull { it.raw.modality }
            .firstOrNull { it != Modality.LLM }
            ?: observations.mapNotNull { it.raw.modality }.firstOrNull()
            ?: Modality.LLM

        // 发布阶段：取最高阶段（GA > PREVIEW > EXPERIMENTAL）
        val releaseObservations = officialServices + timeline.filter { it.raw.isVerified } + hf + defaultRouter
        val releaseStage = releaseObservations.maxByOrNull { ReleaseStage.rank(it.parsed.releaseStage) }
            ?.parsed?.releaseStage ?: ReleaseStage.GA

        // 快照历史：取最新的非空快照
        val latestSnapshotObs = releaseObservations
            .filter { !it.parsed.snapshotTag.isNullOrBlank() }
            .maxByOrNull {
                validTs(it.raw.apiAvailableAt)
                    ?: validTs(it.raw.announcedAt)
                    ?: validTs(it.raw.weightsReleasedAt)
                    ?: 0L
            }
        val latestSnapshotTag = latestSnapshotObs?.parsed?.snapshotTag
        val latestSnapshotAt = latestSnapshotObs?.let {
            validTs(it.raw.apiAvailableAt) ?: validTs(it.raw.announcedAt) ?: validTs(it.raw.weightsReleasedAt)
        }

        // 能力标签取并集
        val capabilities = buildSet {
            observations.forEach { obs ->
                addAll(obs.raw.capabilities)
                addAll(obs.parsed.extractedCapabilities)
            }
        }

        // sourceUrl：Timeline > HF > OpenRouter > models.dev
        val sourceUrl = timeline.firstNotNullOfOrNull { it.raw.sourceUrl?.takeIf(String::isNotBlank) }
            ?: hf.firstNotNullOfOrNull { it.raw.sourceUrl?.takeIf(String::isNotBlank) }
            ?: openRouter.firstNotNullOfOrNull { it.raw.sourceUrl?.takeIf(String::isNotBlank) }
            ?: modelsDev.firstNotNullOfOrNull { it.raw.sourceUrl?.takeIf(String::isNotBlank) }

        val sources = observations.mapTo(linkedSetOf()) { it.raw.source }

        return ResolvedModel(
            id = modelId,
            vendorId = vendorId,
            displayName = displayName,
            family = family,
            modality = modality,
            isOpenWeight = isOpenWeight,
            releaseStage = releaseStage,
            announcedAt = announcedPair?.first,
            apiAvailableAt = apiPair?.first,
            weightsReleasedAt = weightsPair?.first,
            datePrecision = datePrecision,
            sortTimestamp = sortTimestamp,
            latestSnapshotTag = latestSnapshotTag,
            latestSnapshotAt = latestSnapshotAt,
            contextLength = contextLength,
            inputPricePerM = inputPrice,
            outputPricePerM = outputPrice,
            capabilities = capabilities,
            sources = sources,
            sourceUrl = sourceUrl,
            firstSeenAt = firstSeenAt,
            pricingService = priceRow?.raw?.let(ObservationRules::service),
            hasReleaseEvidence = earliestPublic != null,
        )
    }

    private fun validPrice(value: Double?): Double? = value?.takeIf { it.isFinite() && it >= 0.0 }

    private fun String.stripVendorPrefix(): String {
        val idx = indexOf(": ")
        return if (idx in 1..24) substring(idx + 2) else this
    }

    private fun String.cleanDisplayName(): String? = trim().takeIf { it.isNotEmpty() }
}
