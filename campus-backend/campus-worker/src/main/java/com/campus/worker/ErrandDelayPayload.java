package com.campus.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

final class ErrandDelayPayload {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ErrandDelayPayload() {
    }

    static long extractLong(String body, String field) {
        try {
            var root = JSON.readTree(body);
            if (root == null || !root.isObject()) {
                throw new InvalidPayloadException("Delay message must be a JSON object");
            }
            var node = root.get(field);
            if (node == null || (!node.isIntegralNumber() && !node.isTextual())) {
                throw new InvalidPayloadException("Delay message is missing integer field " + field);
            }
            return Long.parseLong(node.asText());
        } catch (JsonProcessingException | NumberFormatException exception) {
            throw new InvalidPayloadException("Invalid delay message field " + field, exception);
        }
    }

    static final class InvalidPayloadException extends IllegalArgumentException {
        InvalidPayloadException(String message) {
            super(message);
        }

        InvalidPayloadException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
