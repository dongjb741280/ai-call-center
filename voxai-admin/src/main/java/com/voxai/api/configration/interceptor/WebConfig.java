package com.voxai.api.configration.interceptor;

import com.voxai.core.mapper.AdminUserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * @author dongjb
 * @date 2026/07/27
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Autowired
    private AdminUserMapper adminUserMapper;

    @Autowired private com.voxai.core.mapper.CompanyMapper companyMapper;
    @Autowired private org.springframework.data.redis.core.RedisTemplate redisTemplate;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/admin/")
                .allowCredentials(true)
                .allowedMethods("GET", "POST", "DELETE", "PUT", "PATCH")
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HttpRequestInteceptor(adminUserMapper, companyMapper, redisTemplate))
                .addPathPatterns("/call/**")
                .addPathPatterns("/config/**")
                .addPathPatterns("/admin/**")
                .excludePathPatterns("/index/*", "/config/crmCallRecording/**", "/**/*.js", "/**/*.css", "/**/*.png");
    }


}
