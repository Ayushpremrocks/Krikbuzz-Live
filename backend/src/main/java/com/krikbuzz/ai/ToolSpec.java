package com.krikbuzz.ai;

import tools.jackson.databind.JsonNode;

/** A typed tool the model may choose; {@code parameters} is a JSON Schema object. */
public record ToolSpec(String name, String description, JsonNode parameters) {
}
