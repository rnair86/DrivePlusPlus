import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;

// publish <messageId> <body>: durable queue, persistent message, waits for the broker confirm.
// read: prints the stored message and returns it to the queue.
public class BrokerIdentityProof {
    private static final String QUEUE = "proof.durable";

    public static void main(String[] args) throws Exception {
        String[] auth = System.getenv("REHEARSAL_RABBIT_AUTH").split(":", 2);
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost("127.0.0.1");
        factory.setPort(35672);
        factory.setUsername(auth[0]);
        factory.setPassword(auth[1]);
        // Only the connection is auto-closed: the broker itself closes a channel that asks for a missing queue.
        try (var connection = factory.newConnection()) {
            var channel = connection.createChannel();
            if (args[0].equals("publish")) {
                channel.queueDeclare(QUEUE, true, false, false, null);
                channel.confirmSelect();
                var properties = new AMQP.BasicProperties.Builder()
                        .deliveryMode(2).contentType("application/json").messageId(args[1]).build();
                channel.basicPublish("", QUEUE, true, properties, args[2].getBytes("UTF-8"));
                channel.waitForConfirmsOrDie(10_000);
                System.out.println("confirmed " + args[1]);
                return;
            }
            try {
                GetResponse message = channel.basicGet(QUEUE, false);
                if (message == null) {
                    System.out.println("queue present, no message");
                    return;
                }
                System.out.println("id=" + message.getProps().getMessageId() + " deliveryMode="
                        + message.getProps().getDeliveryMode() + " body=" + new String(message.getBody(), "UTF-8"));
                channel.basicNack(message.getEnvelope().getDeliveryTag(), false, true);
            } catch (java.io.IOException missing) {
                System.out.println("queue " + QUEUE + " does not exist");
            }
        }
    }
}
