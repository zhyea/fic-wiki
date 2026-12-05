package org.chobit.ficwiki.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 抽取用的 JSON Schema。交给 Ollama 的 {@code format} 字段做**结构强制**，
 * 而不是靠 prompt 自我约束 —— 小模型的格式漂移必须用 schema 堵死。
 *
 * <p>两段式：先只出人名（输出极短，几乎不给退化循环留空间），再基于已确认的人名判关系。
 * 出处不交给模型写，由本地按字面检索原文生成，模型没有编造 quote 的机会。
 *
 * <p>关系类型是封闭枚举：开放词表会让图例、筛选、配色全部失效。
 */
public final class ExtractionSchema {

    public static final List<String> RELATION_KINDS = List.of(
            "血亲", "师徒", "同门", "盟友", "主仆", "恋慕", "敌对", "宿敌");

    /** 第一段：只出人名。 */
    public static final JsonNode NAMES = parse("""
            {
              "type": "object",
              "properties": {
                "names": { "type": "array", "items": { "type": "string" } }
              },
              "required": ["names"]
            }
            """);

    /** 第二段：只出关系，人名由我方给定。 */
    public static final JsonNode RELATIONS = parse("""
            {
              "type": "object",
              "properties": {
                "relations": {
                  "type": "array",
                  "items": {
                    "type": "object",
                    "properties": {
                      "from":  { "type": "string" },
                      "to":    { "type": "string" },
                      "kind":  { "type": "string", "enum": ["血亲","师徒","同门","盟友","主仆","恋慕","敌对","宿敌"] }
                    },
                    "required": ["from", "to", "kind"]
                  }
                }
              },
              "required": ["relations"]
            }
            """);

    private ExtractionSchema() {
    }

    private static JsonNode parse(String json) {
        try {
            return new ObjectMapper().readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("内置抽取 schema 解析失败", e);
        }
    }
}
