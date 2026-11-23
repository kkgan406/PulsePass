package com.pulsepass.activity;

import com.pulsepass.common.ApiException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class ActivityService {
    private final ActivityRepository repository;
    public ActivityService(ActivityRepository repository) { this.repository = repository; }
    public ActivityDto.View create(ActivityDto.Create request) {
        validateTime(request.startsAt()); validateTime(request.saleStartsAt()); validateTime(request.saleEndsAt());
        if (!request.saleEndsAt().isAfter(request.saleStartsAt())) throw ApiException.badRequest("Sale end must be after sale start");
        return get(repository.insert(request));
    }
    private void validateTime(OffsetDateTime value) {
        var utc = value.withOffsetSameInstant(ZoneOffset.UTC);
        if (utc.getYear() < 1000 || utc.getYear() > 9999 || utc.getNano() % 1_000_000 != 0)
            throw ApiException.badRequest("Time must be within MySQL range and have at most millisecond precision");
    }
    public ActivityDto.View get(long id) {
        if (id <= 0) throw ApiException.badRequest("ID must be positive");
        return repository.find(id).orElseThrow(() -> ApiException.notFound("Activity not found"));
    }
    public List<ActivityDto.View> page(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw ApiException.badRequest("Invalid page or pageSize");
        return repository.page(size, (long)page * size);
    }
}
