import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentHashMap.KeySetView;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class ServidorLeilao {
    // Altere este valor para definir o máximo de clientes simultâneos.
    private static final int LIMITE_CLIENTES = 10;
    private static final int PORTA_PADRAO = 5000;

    private final int porta;
    private final AtomicInteger clientesConectados = new AtomicInteger();
    private final AtomicInteger proximoIdLeilao = new AtomicInteger(1);
    private final KeySetView<AtendenteCliente, Boolean> clientes = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<Integer, Leilao> leiloes = new ConcurrentHashMap<>();
    private final ScheduledExecutorService agendador = Executors.newScheduledThreadPool(1);

    private ServidorLeilao(int porta) {
        this.porta = porta;
    }

    public static void main(String[] argumentos) {
        int porta = PORTA_PADRAO;
        if (argumentos.length > 1) {
            System.err.println("Uso: java ServidorLeilao [porta]");
            return;
        }
        if (argumentos.length == 1) {
            try {
                porta = Integer.parseInt(argumentos[0]);
                if (porta < 1 || porta > 65535) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException erro) {
                System.err.println("Porta inválida: " + argumentos[0]);
                return;
            }
        }
        new ServidorLeilao(porta).iniciar();
    }

    private void iniciar() {
        registrar("Servidor iniciado na porta " + porta + ". Limite de clientes: " + LIMITE_CLIENTES + ".");
        try (ServerSocket soqueteServidor = new ServerSocket(porta)) {
            while (true) {
                Socket soquete = soqueteServidor.accept();
                if (clientesConectados.incrementAndGet() > LIMITE_CLIENTES) {
                    clientesConectados.decrementAndGet();
                    recusarServidorLotado(soquete);
                    continue;
                }
                registrar("Nova conexão de " + soquete.getRemoteSocketAddress() + ".");
                Thread atendimentoCliente = new Thread(new AtendenteCliente(soquete),
                        "atendimento-cliente-" + soquete.getPort());
                atendimentoCliente.start();
            }
        } catch (IOException erro) {
            registrar("Falha no servidor: " + erro.getMessage());
        } finally {
            agendador.shutdownNow();
        }
    }

    private void recusarServidorLotado(Socket soquete) {
        try (Socket soqueteRecusado = soquete;
             PrintWriter saida = new PrintWriter(soqueteRecusado.getOutputStream(), true, StandardCharsets.UTF_8)) {
            saida.println("ERRO|Servidor cheio; tente novamente mais tarde.");
            registrar("Conexão recusada: limite de " + LIMITE_CLIENTES + " clientes atingido.");
        } catch (IOException erro) {
            registrar("Não foi possível responder à conexão recusada: " + erro.getMessage());
        }
    }

    private void criarLeilao(AtendenteCliente criador, String[] campos) {
        if (campos.length != 4 || campos[1].trim().isEmpty() || campos[1].contains("|")) {
            criador.enviar("ERRO|Informe um nome de produto sem o caractere |.");
            return;
        }
        final double lanceInicial;
        final int duracaoSegundos;
        try {
            lanceInicial = Double.parseDouble(campos[2].replace(',', '.'));
            duracaoSegundos = Integer.parseInt(campos[3]);
            if (!Double.isFinite(lanceInicial) || lanceInicial < 0
                    || duracaoSegundos < 1 || duracaoSegundos > 86400) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException erro) {
            criador.enviar("ERRO|Lance inicial deve ser >= 0 e duração deve estar entre 1 e 86400 segundos.");
            return;
        }

        String nomeProduto = campos[1].trim();
        int id = proximoIdLeilao.getAndIncrement();
        Leilao leilao = new Leilao(id, nomeProduto, lanceInicial);
        leiloes.put(id, leilao);
        criador.enviar("PRODUTO_CADASTRADO|" + id + "|" + nomeProduto);
        transmitir("LEILAO_INICIADO|" + id + "|" + nomeProduto + "|" + lanceInicial
                + "|" + duracaoSegundos + "|" + criador.nome);
        registrar("Leilão #" + id + " iniciado para \"" + nomeProduto + "\" por " + criador.nome
                + "; lance inicial " + formatarValor(lanceInicial) + "; duração " + duracaoSegundos + "s.");
        agendador.schedule(() -> encerrarLeilao(leilao), duracaoSegundos, TimeUnit.SECONDS);
    }

    private void registrarLance(AtendenteCliente participante, String[] campos) {
        if (campos.length != 3) {
            participante.enviar("ERRO|Uso: lance|id_do_leilao|valor");
            return;
        }
        final int id;
        final double valor;
        try {
            id = Integer.parseInt(campos[1]);
            valor = Double.parseDouble(campos[2].replace(',', '.'));
            if (!Double.isFinite(valor) || valor < 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException erro) {
            participante.enviar("ERRO|ID ou valor de lance inválido.");
            return;
        }

        Leilao leilao = leiloes.get(id);
        if (leilao == null) {
            participante.enviar("ERRO|Leilão não encontrado.");
            return;
        }
        synchronized (leilao) {
            if (leilao.encerrado) {
                participante.enviar("ERRO|Este leilão já foi encerrado.");
                return;
            }
            if ((!leilao.temLance && valor < leilao.lanceInicial)
                    || (leilao.temLance && valor <= leilao.maiorLance)) {
                participante.enviar("ERRO|O lance deve ser no mínimo o valor inicial e superar o maior lance atual.");
                return;
            }
            leilao.maiorLance = valor;
            leilao.vencedor = participante.nome;
            leilao.temLance = true;
            registrar("Lance no leilão #" + id + ": " + participante.nome + " ofereceu " + formatarValor(valor) + ".");
            transmitir("ATUALIZACAO_LANCE|" + id + "|" + leilao.nomeProduto + "|" + participante.nome + "|" + valor);
        }
    }

    private void encerrarLeilao(Leilao leilao) {
        synchronized (leilao) {
            if (leilao.encerrado) {
                return;
            }
            leilao.encerrado = true;
            if (leilao.temLance) {
                transmitir("LEILAO_ENCERRADO|" + leilao.id + "|" + leilao.nomeProduto + "|"
                        + leilao.vencedor + "|" + leilao.maiorLance);
                registrar("Leilão #" + leilao.id + " encerrado. Vencedor: " + leilao.vencedor
                        + ", produto: \"" + leilao.nomeProduto + "\", valor: " + formatarValor(leilao.maiorLance) + ".");
            } else {
                transmitir("LEILAO_ENCERRADO|" + leilao.id + "|" + leilao.nomeProduto + "||");
                registrar("Leilão #" + leilao.id + " encerrado sem lances para \"" + leilao.nomeProduto + "\".");
            }
        }
    }

    private void enviarListaLeiloes(AtendenteCliente destinatario) {
        for (Map.Entry<Integer, Leilao> entradaMapa : leiloes.entrySet()) {
            Leilao leilao = entradaMapa.getValue();
            synchronized (leilao) {
                String estado = leilao.encerrado ? "ENCERRADO" : "ABERTO";
                String lider = leilao.temLance ? leilao.vencedor : "-";
                destinatario.enviar("ITEM_LISTA|" + leilao.id + "|" + leilao.nomeProduto + "|"
                        + estado + "|" + leilao.maiorLance + "|" + lider);
            }
        }
        destinatario.enviar("FIM_LISTA");
        registrar("Lista de leilões enviada para " + destinatario.nome + ".");
    }

    private void transmitir(String mensagem) {
        for (AtendenteCliente cliente : clientes) {
            cliente.enviar(mensagem);
        }
    }

    private static String formatarValor(double valor) {
        return String.format(Locale.US, "%.2f", valor);
    }

    private static void registrar(String mensagem) {
        System.out.println("[SERVIDOR] " + mensagem);
    }

    private static String limpar(String valor) {
        return valor.replace('\n', ' ').replace('\r', ' ');
    }

    private final class AtendenteCliente implements Runnable {
        private final Socket soquete;
        private PrintWriter saida;
        private String nome;
        private boolean encerramentoSolicitado;

        private AtendenteCliente(Socket soquete) {
            this.soquete = soquete;
        }

        @Override
        public void run() {
            try (Socket soqueteCliente = soquete;
                 BufferedReader entrada = new BufferedReader(
                         new InputStreamReader(soqueteCliente.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter escritor = new PrintWriter(
                         soqueteCliente.getOutputStream(), true, StandardCharsets.UTF_8)) {
                saida = escritor;
                soqueteCliente.setSoTimeout(15000);
                String apresentacao = entrada.readLine();
                if (!cadastrar(apresentacao)) {
                    return;
                }
                soqueteCliente.setSoTimeout(0);
                enviar("BEM_VINDO|" + nome);

                String linha;
                while ((linha = entrada.readLine()) != null) {
                    processar(linha);
                }
            } catch (IOException erro) {
                if (nome != null && !encerramentoSolicitado) {
                    registrar("Conexão de " + nome + " encerrada: " + erro.getMessage());
                } else if (nome == null) {
                    registrar("Falha durante a conexão inicial: " + erro.getMessage());
                }
            } finally {
                if (nome != null) {
                    clientes.remove(this);
                    registrar(nome + " desconectado (" + clientes.size() + "/" + LIMITE_CLIENTES + ").");
                }
                clientesConectados.decrementAndGet();
            }
        }

        private boolean cadastrar(String apresentacao) {
            if (apresentacao == null || !apresentacao.startsWith("OLA|") || apresentacao.length() <= 4) {
                enviar("ERRO|Envie OLA|nome como primeira mensagem.");
                return false;
            }
            String nomeSolicitado = apresentacao.substring(4).trim();
            if (nomeSolicitado.isEmpty() || nomeSolicitado.contains("|")) {
                enviar("ERRO|Nome inválido.");
                return false;
            }
            synchronized (clientes) {
                for (AtendenteCliente cliente : clientes) {
                    if (cliente.nome != null && cliente.nome.equalsIgnoreCase(nomeSolicitado)) {
                        enviar("ERRO|Este nome já está em uso.");
                        return false;
                    }
                }
                nome = limpar(nomeSolicitado);
                clientes.add(this);
                registrar(nome + " conectado (" + clientes.size() + "/" + LIMITE_CLIENTES + ").");
            }
            return true;
        }

        private void processar(String linha) {
            String[] campos = linha.split("\\|", -1);
            switch (campos[0].toUpperCase(Locale.ROOT)) {
                case "PRODUTO":
                    criarLeilao(this, campos);
                    break;
                case "LANCE":
                    registrarLance(this, campos);
                    break;
                case "LISTAR":
                    enviarListaLeiloes(this);
                    break;
                case "SAIR":
                    encerramentoSolicitado = true;
                    enviar("TCHAU");
                    try {
                        soquete.close();
                    } catch (IOException erro) {
                        registrar("Falha ao fechar conexão de " + nome + ": " + erro.getMessage());
                    }
                    break;
                default:
                    enviar("ERRO|Comando desconhecido. Envie AJUDA para ver os comandos.");
                    break;
            }
        }

        private synchronized void enviar(String mensagem) {
            if (saida != null) {
                saida.println(limpar(mensagem));
            }
        }
    }

    private static final class Leilao {
        private final int id;
        private final String nomeProduto;
        private final double lanceInicial;
        private double maiorLance;
        private String vencedor;
        private boolean temLance;
        private boolean encerrado;

        private Leilao(int id, String nomeProduto, double lanceInicial) {
            this.id = id;
            this.nomeProduto = nomeProduto;
            this.lanceInicial = lanceInicial;
            this.maiorLance = lanceInicial;
        }
    }
}
