package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.PublicVenue;
import com.yellres.biliscout.service.ResearchData.Source;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

@Component
class PublicVenueDirectory {
    private static final Pattern DISTRICT = Pattern.compile("[\\p{IsHan}]{2,4}区");
    private static final Pattern IMAX_FORMAT = Pattern.compile(
            "(?i)(?<![a-z])(?:GT|CoLa|XT|70\\s*mm)(?![a-z])|1[.:]43|双激光|胶片|氙灯|数字\\s*IMAX");
    private final List<Entry> entries;

    PublicVenueDirectory(ObjectMapper json) throws IOException {
        try (var input = new ClassPathResource("public-venues.json").getInputStream()) {
            entries = json.readValue(input, new TypeReference<List<Entry>>() {});
        }
    }

    List<PublicVenue> find(LocalVenue venue, String question) {
        if (venue == null) return List.of();
        var district = DISTRICT.matcher(question);
        String requestedDistrict = district.find() && !district.group().endsWith("市区") ? district.group() : "";
        List<String> formats = venue.imaxCinema()
                ? IMAX_FORMAT.matcher(question).results().map(match -> match.group()).toList() : List.of();

        return entries.stream()
                .filter(entry -> entry.city().equals(venue.location()) || entry.area().equals(venue.location()))
                .filter(entry -> entry.topic().equals(venue.topic()))
                .filter(entry -> requestedDistrict.isEmpty()
                        || !entry.area().isBlank() && requestedDistrict.endsWith(entry.area()))
                .filter(entry -> venue.year() == null || entry.publishedOn().getYear() == venue.year())
                .filter(entry -> formats.stream().allMatch(format -> ReportSummary.containsNormalized(entry.detail(), format)))
                .map(Entry::asResult)
                .toList();
    }

    private record Entry(String city, String topic, String name, String area, String detail,
                         LocalDate publishedOn, String sourceTitle, String sourceUrl) {
        PublicVenue asResult() {
            return new PublicVenue(name, area, detail, publishedOn.toString(),
                    new Source(sourceUrl, sourceTitle, null, sourceUrl, null));
        }
    }
}
