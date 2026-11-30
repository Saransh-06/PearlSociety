package in.pearlsociety.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI pearlSocietyOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Pearl Society API")
                        .description("Smart Society. Seamless Payments. — REST API for residential society maintenance payment management.")
                        .version("v1.0.0-SNAPSHOT")
                        .contact(new Contact().name("Pearl Society Team")))
                .servers(List.of(
                        new Server().url("/").description("Current"),
                        new Server().url("http://localhost:8080").description("Local Development")
                ));
    }
}
