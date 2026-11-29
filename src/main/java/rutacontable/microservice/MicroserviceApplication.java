package rutacontable.microservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableAsync;
import rutacontable.microservice.telegram.TelegramProperties;

@SpringBootApplication
@EnableAsync // NotificacionService envia las notificaciones en segundo plano
@EnableConfigurationProperties(TelegramProperties.class)
public class MicroserviceApplication {

	public static void main(String[] args) {
		SpringApplication.run(MicroserviceApplication.class, args);
	}

}
