package ru.sfu.stankevich.config;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import ru.sfu.stankevich.domain.enums.RequestStatus;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final Path uploadPath;

    public WebConfig(AppProperties properties) {
        this.uploadPath =
                Paths.get(properties.getStorage().getUploadDir()).toAbsolutePath().normalize();
    }

    @PostConstruct
    public void initUploadDirectory() {
        try {
            Files.createDirectories(this.uploadPath);
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Failed to create upload directory: " + this.uploadPath, ex);
        }
    }

    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(String.class, RequestStatus.class, RequestStatus::fromValue);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = uploadPath.toUri().toString();
        if (!location.endsWith("/")) {
            location = location + "/";
        }
        registry.addResourceHandler("/uploads/**").addResourceLocations(location);
    }
}
