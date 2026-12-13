import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public class ClienteLeilao {
    private static final String HOST_PADRAO = "127.0.0.1";
    private static final int PORTA_PADRAO = 5000;
    private static final String FIM_DA_CONEXAO = "\u0000FIM_DA_CONEXAO";

    public static void main(String[] argumentos) {
        if (argumentos.length > 3) {
            System.err.println("Uso: java ClienteLeilao [servidor] [porta] [nome]");
            return;
        }

        String enderecoServidor = argumentos.length >= 1 ? argumentos[0] : HOST_PADRAO;
        int porta = PORTA_PADRAO;
        if (argumentos.length >= 2) {
            try {
                porta = Integer.parseInt(argumentos[1]);
                if (porta < 1 || porta > 65535) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException erro) {
                System.err.println("Porta inválida: " + argumentos[1]);
                return;
            }
        }

        try (Scanner terminal = new Scanner(System.in, StandardCharsets.UTF_8)) {
            String nome = argumentos.length == 3 ? argumentos[2].trim() : solicitarTexto(terminal, "Nome do participante: ");
            if (nome == null || nome.isEmpty() || nome.contains("|")) {
                System.err.println("Nome inválido. O nome não pode estar vazio nem conter |.");
                return;
            }

            try (Socket soquete = new Socket(enderecoServidor, porta);
                 BufferedReader entrada = new BufferedReader(
                         new InputStreamReader(soquete.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter saida = new PrintWriter(soquete.getOutputStream(), true, StandardCharsets.UTF_8)) {
                saida.println("OLA|" + nome);
                String respostaInicial = entrada.readLine();
                if (respostaInicial == null) {
                    System.err.println("O servidor encerrou a conexão durante o cadastro.");
                    return;
                }
                if (respostaInicial.startsWith("ERRO|")) {
                    System.err.println("Cadastro recusado: " + respostaInicial.substring(5));
                    return;
                }
                System.out.println("[SERVIDOR] " + formatarMensagem(respostaInicial));

                BlockingQueue<String> mensagensRecebidas = new LinkedBlockingQueue<>();
                AtomicBoolean acompanhandoLeiloes = new AtomicBoolean();
                Thread threadLeitor = new Thread(
                        () -> receberMensagens(entrada, mensagensRecebidas, acompanhandoLeiloes),
                        "leitor-servidor");
                threadLeitor.setDaemon(true);
                threadLeitor.start();

                executarMenu(terminal, saida, mensagensRecebidas, acompanhandoLeiloes);
            }
        } catch (IOException erro) {
            System.err.println("Não foi possível conectar ao servidor: " + erro.getMessage());
        }
    }

    private static void executarMenu(
            Scanner terminal, PrintWriter saida, BlockingQueue<String> mensagensRecebidas,
            AtomicBoolean acompanhandoLeiloes) {
        while (true) {
            System.out.println("\n=== Menu do leilão ===");
            System.out.println("1 - Cadastrar produto e iniciar leilão");
            System.out.println("2 - Acompanhar leilões ao vivo");
            System.out.println("3 - Ajuda");
            System.out.println("0 - Sair");
            String opcao = solicitarTexto(terminal, "Escolha uma opção: ");
            if (opcao == null) {
                saida.println("SAIR");
                return;
            }
            imprimirMensagensPendentes(mensagensRecebidas);

            switch (opcao.trim()) {
                case "1":
                    cadastrarProduto(terminal, saida);
                    break;
                case "2":
                    acompanharLeiloes(terminal, saida, mensagensRecebidas, acompanhandoLeiloes);
                    break;
                case "3":
                    mostrarAjuda();
                    break;
                case "0":
                    saida.println("SAIR");
                    return;
                default:
                    System.out.println("Opção inválida. Escolha 0, 1, 2 ou 3.");
                    break;
            }
        }
    }

    private static void cadastrarProduto(Scanner terminal, PrintWriter saida) {
        String nomeProduto = solicitarTexto(terminal, "Nome do produto: ");
        if (nomeProduto == null || nomeProduto.trim().isEmpty() || nomeProduto.contains("|")) {
            System.out.println("Nome inválido. Informe um nome sem o caractere |.");
            return;
        }

        Double lanceInicial = solicitarValor(terminal, "Lance inicial em R$ (ex.: 10,50): ", 0);
        if (lanceInicial == null) {
            return;
        }
        Integer duracaoSegundos = solicitarInteiro(terminal,
                "Duração do leilão em segundos (de 1 a 86400): ", 1, 86400);
        if (duracaoSegundos == null) {
            return;
        }
        saida.println("PRODUTO|" + nomeProduto.trim() + "|" + lanceInicial + "|" + duracaoSegundos);
        System.out.println("Cadastro enviado. O servidor confirmará o início do leilão.");
    }

    private static void enviarLance(Scanner terminal, PrintWriter saida) {
        Integer idLeilao = solicitarInteiro(terminal, "Número (ID) do leilão: ", 1, Integer.MAX_VALUE);
        if (idLeilao == null) {
            return;
        }
        Double valor = solicitarValor(terminal, "Valor do seu lance em R$ (ex.: 15,75): ", 0);
        if (valor == null) {
            return;
        }
        saida.println("LANCE|" + idLeilao + "|" + valor);
        System.out.println("Lance enviado. Aguarde a confirmação do servidor.");
    }

    private static String solicitarTexto(Scanner terminal, String pergunta) {
        System.out.print(pergunta);
        return terminal.hasNextLine() ? terminal.nextLine() : null;
    }

    private static Double solicitarValor(Scanner terminal, String pergunta, double minimo) {
        while (true) {
            String entrada = solicitarTexto(terminal, pergunta);
            if (entrada == null) {
                return null;
            }
            try {
                double valor = Double.parseDouble(entrada.trim().replace(',', '.'));
                if (Double.isFinite(valor) && valor >= minimo) {
                    return valor;
                }
            } catch (NumberFormatException erro) {
            }
            System.out.println("Informe um valor numérico igual ou maior que " + minimo + ".");
        }
    }

    private static Integer solicitarInteiro(Scanner terminal, String pergunta, int minimo, int maximo) {
        while (true) {
            String entrada = solicitarTexto(terminal, pergunta);
            if (entrada == null) {
                return null;
            }
            try {
                int valor = Integer.parseInt(entrada.trim());
                if (valor >= minimo && valor <= maximo) {
                    return valor;
                }
            } catch (NumberFormatException erro) {
            }
            System.out.println("Informe um número inteiro entre " + minimo + " e " + maximo + ".");
        }
    }

    private static void mostrarAjuda() {
        System.out.println("\nComo participar:");
        System.out.println("- Cadastre o produto informando nome, lance inicial e duração.");
        System.out.println("- Acompanhe os leilões ao vivo para ver os lances e os vencedores.");
        System.out.println("- Digite 'voltar' durante o acompanhamento para retornar ao menu.");
        System.out.println("- Durante o acompanhamento, digite 'lance' para fazer uma oferta sem sair da tela.");
        System.out.println("- O primeiro lance deve alcançar o valor inicial; os próximos devem superar o maior lance.");
        System.out.println("- O servidor anuncia os lances e informa o vencedor quando o tempo terminar.");
    }

    private static void acompanharLeiloes(
            Scanner terminal, PrintWriter saida, BlockingQueue<String> mensagensRecebidas,
            AtomicBoolean acompanhandoLeiloes) {
        synchronized (acompanhandoLeiloes) {
            imprimirMensagensPendentes(mensagensRecebidas);
            acompanhandoLeiloes.set(true);
            System.out.println("\n=== Acompanhamento ao vivo dos leilões ===");
            System.out.println("Lances e encerramentos aparecerão aqui em tempo real.");
        }
        saida.println("LISTAR");
        try {
            while (true) {
                String comando = solicitarTexto(
                        terminal, "Digite 'lance' para ofertar ou 'voltar' para retornar ao menu: ");
                if (comando == null) {
                    saida.println("SAIR");
                    return;
                }
                if (comando.trim().equalsIgnoreCase("voltar")) {
                    return;
                }
                if (comando.trim().equalsIgnoreCase("lance")) {
                    enviarLance(terminal, saida);
                } else {
                    System.out.println("Digite 'lance' para fazer uma oferta ou 'voltar' para retornar ao menu.");
                }
            }
        } finally {
            synchronized (acompanhandoLeiloes) {
                acompanhandoLeiloes.set(false);
            }
        }
    }

    private static void imprimirMensagensPendentes(BlockingQueue<String> mensagensRecebidas) {
        String linha;
        while ((linha = mensagensRecebidas.poll()) != null) {
            if (linha.equals(FIM_DA_CONEXAO)) {
                System.out.println("[SISTEMA] Conexão encerrada pelo servidor.");
            } else {
                System.out.println("\n[SERVIDOR] " + formatarMensagem(linha));
            }
        }
    }

    private static void receberMensagens(
            BufferedReader entrada, BlockingQueue<String> mensagensRecebidas,
            AtomicBoolean acompanhandoLeiloes) {
        try {
            String linha;
            while ((linha = entrada.readLine()) != null) {
                synchronized (acompanhandoLeiloes) {
                    if (acompanhandoLeiloes.get()) {
                        System.out.println("\n[SERVIDOR] " + formatarMensagem(linha));
                    } else {
                        mensagensRecebidas.offer(linha);
                    }
                }
            }
        } catch (IOException erro) {
            synchronized (acompanhandoLeiloes) {
                if (acompanhandoLeiloes.get()) {
                    System.out.println("\n[SISTEMA] Erro ao receber dados: " + erro.getMessage());
                } else {
                    mensagensRecebidas.offer("ERRO|Falha ao receber dados: " + erro.getMessage());
                }
            }
        } finally {
            synchronized (acompanhandoLeiloes) {
                if (acompanhandoLeiloes.get()) {
                    System.out.println("\n[SISTEMA] Conexão encerrada pelo servidor.");
                } else {
                    mensagensRecebidas.offer(FIM_DA_CONEXAO);
                }
            }
        }
    }

    private static String formatarMensagem(String linha) {
        String[] campos = linha.split("\\|", -1);
        switch (campos[0]) {
            case "BEM_VINDO":
                return "Bem-vindo, " + campos[1] + "!";
            case "PRODUTO_CADASTRADO":
                return "Produto cadastrado no leilão #" + campos[1] + ": " + campos[2];
            case "LEILAO_INICIADO":
                return "Leilão #" + campos[1] + " iniciado: " + campos[2] + " | lance inicial "
                        + campos[3] + " | duração " + campos[4] + "s | cadastrado por " + campos[5];
            case "ATUALIZACAO_LANCE":
                return "Novo maior lance no leilão #" + campos[1] + " (" + campos[2] + "): "
                        + campos[3] + " ofereceu " + campos[4];
            case "LEILAO_ENCERRADO":
                return campos.length > 3 && !campos[3].isEmpty()
                        ? "Leilão #" + campos[1] + " encerrado: vencedor " + campos[3] + " com lance " + campos[4]
                        : "Leilão #" + campos[1] + " encerrado sem lances.";
            case "ITEM_LISTA":
                return "#" + campos[1] + " | " + campos[2] + " | " + campos[3]
                        + " | maior lance: " + campos[4] + " | líder: " + campos[5];
            case "FIM_LISTA":
                return "Fim da lista.";
            case "ERRO":
                return "Erro: " + String.join("|", campos).substring(5);
            case "TCHAU":
                return "Desconectado.";
            default:
                return linha;
        }
    }
}
