package com.yellres.biliscout.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class LocalApiFilterTest {

    @Test
    void blocksRemoteHostsWhenRemoteDisabled() throws Exception {
        var filter = new LocalApiFilter(false, "");
        var request = new MockHttpServletRequest("GET", "/api/tasks");
        request.setServerName("demo.cpolar.cn");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(403, response.getStatus());
    }

    @Test
    void allowsSameOriginRemoteAndProtectsWithCookieOrBasicAuth() throws Exception {
        var filter = new LocalApiFilter(true, "bili888");

        var directLocal = new MockHttpServletRequest("GET", "/api/tasks");
        directLocal.setServerName("127.0.0.1");
        var directResponse = new MockHttpServletResponse();
        filter.doFilter(directLocal, directResponse, new MockFilterChain());
        assertEquals(200, directResponse.getStatus());

        var unauthPage = new MockHttpServletRequest("GET", "/");
        unauthPage.setServerName("demo.cpolar.cn");
        var unauthPageResp = new MockHttpServletResponse();
        filter.doFilter(unauthPage, unauthPageResp, new MockFilterChain());
        assertEquals(200, unauthPageResp.getStatus());
        assertTrue(unauthPageResp.getContentAsString().contains("请输入访问口令"));

        var unauthApi = new MockHttpServletRequest("GET", "/api/tasks");
        unauthApi.setServerName("demo.cpolar.cn");
        var unauthApiResp = new MockHttpServletResponse();
        filter.doFilter(unauthApi, unauthApiResp, new MockFilterChain());
        assertEquals(401, unauthApiResp.getStatus());

        var badSubmit = new MockHttpServletRequest("POST", "/__biliscout_auth");
        badSubmit.setServerName("demo.cpolar.cn");
        badSubmit.addHeader("Origin", "https://demo.cpolar.cn");
        badSubmit.setParameter("password", "wrong");
        var badSubmitResp = new MockHttpServletResponse();
        filter.doFilter(badSubmit, badSubmitResp, new MockFilterChain());
        assertEquals(401, badSubmitResp.getStatus());
        assertTrue(badSubmitResp.getContentAsString().contains("口令不正确"));

        var goodSubmit = new MockHttpServletRequest("POST", "/__biliscout_auth");
        goodSubmit.setServerName("demo.cpolar.cn");
        goodSubmit.addHeader("Origin", "https://demo.cpolar.cn");
        goodSubmit.addHeader("X-Forwarded-Proto", "https");
        goodSubmit.setParameter("password", "bili888");
        var goodSubmitResp = new MockHttpServletResponse();
        filter.doFilter(goodSubmit, goodSubmitResp, new MockFilterChain());
        assertEquals(303, goodSubmitResp.getStatus());
        var setCookie = goodSubmitResp.getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("BS_AUTH="));
        assertTrue(setCookie.contains("Secure"));
        var cookieValue = setCookie.split(";", 2)[0].split("=", 2)[1];

        var cookiePost = new MockHttpServletRequest("POST", "/api/tasks");
        cookiePost.setServerName("demo.cpolar.cn");
        cookiePost.addHeader("Origin", "https://demo.cpolar.cn");
        cookiePost.setCookies(new jakarta.servlet.http.Cookie("BS_AUTH", cookieValue));
        var cookieResp = new MockHttpServletResponse();
        filter.doFilter(cookiePost, cookieResp, new MockFilterChain());
        assertEquals(200, cookieResp.getStatus());

        var authHeader = "Basic " + Base64.getEncoder().encodeToString("friend:bili888".getBytes(StandardCharsets.UTF_8));
        var crossSitePost = new MockHttpServletRequest("POST", "/api/tasks");
        crossSitePost.setServerName("demo.cpolar.cn");
        crossSitePost.addHeader("Origin", "https://evil.example");
        crossSitePost.addHeader("Authorization", authHeader);
        var crossSiteResponse = new MockHttpServletResponse();
        filter.doFilter(crossSitePost, crossSiteResponse, new MockFilterChain());
        assertEquals(403, crossSiteResponse.getStatus());
    }
}
