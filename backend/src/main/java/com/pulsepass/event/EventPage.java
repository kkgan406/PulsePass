package com.pulsepass.event;

import java.util.List;

public record EventPage(List<EventView> items, int page, int size, long totalElements) {}
