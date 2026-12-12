package com.yellres.biliscout.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicVenueDirectoryTest {
    @Test
    void respectsCityDistrictYearAndRequestedImaxFormat() throws Exception {
        var directory = new PublicVenueDirectory(new ObjectMapper());
        assertEquals(2, directory.find(new LocalVenue("无锡", "IMAX 影院", 2026),
                "无锡锡山区 IMAX 影院").size());
        assertTrue(directory.find(new LocalVenue("苏州", "IMAX 影院", 2026), "苏州 IMAX 影院").isEmpty());
        assertTrue(directory.find(new LocalVenue("无锡", "IMAX 影院", 2025), "无锡 2025 IMAX 影院").isEmpty());
        assertTrue(directory.find(new LocalVenue("无锡", "IMAX 影院", 2026), "无锡 IMAX GT 影院").isEmpty());
    }
}
