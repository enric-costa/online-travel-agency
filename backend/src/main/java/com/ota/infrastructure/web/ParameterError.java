package com.ota.infrastructure.web;

/**
 * One invalid request parameter: which one, a machine-readable code and a human-readable message.
 */
record ParameterError(String parameter, String code, String message) {
}
