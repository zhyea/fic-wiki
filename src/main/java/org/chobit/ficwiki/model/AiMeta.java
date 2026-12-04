package org.chobit.ficwiki.model;

/**
 * AI 生产元数据。modelDigest 用于换模型后精确识别哪些词条需要重跑。
 */
public record AiMeta(
        String model,
        String modelDigest,
        String generatedAt,
        Double confidence,
        boolean reviewed
) {
}
