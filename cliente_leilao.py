import math
import queue
import socket
import sys
import threading

HOST_PADRAO = "127.0.0.1"
PORTA_PADRAO = 5000
FIM_DA_CONEXAO = "\0FIM_DA_CONEXAO"


def formatar_mensagem(linha):
    campos = linha.split("|")
    tipo = campos[0]
    if tipo == "BEM_VINDO":
        return f"Bem-vindo, {campos[1]}!"
    if tipo == "PRODUTO_CADASTRADO":
        return f"Produto cadastrado no leilão #{campos[1]}: {campos[2]}"
    if tipo == "LEILAO_INICIADO":
        return (
            f"Leilão #{campos[1]} iniciado: {campos[2]} | lance inicial {campos[3]} "
            f"| duração {campos[4]}s | cadastrado por {campos[5]}"
        )
    if tipo == "ATUALIZACAO_LANCE":
        return (
            f"Novo maior lance no leilão #{campos[1]} ({campos[2]}): "
            f"{campos[3]} ofereceu {campos[4]}"
        )
    if tipo == "LEILAO_ENCERRADO":
        if len(campos) > 3 and campos[3]:
            return f"Leilão #{campos[1]} encerrado: vencedor {campos[3]} com lance {campos[4]}"
        return f"Leilão #{campos[1]} encerrado sem lances."
    if tipo == "ITEM_LISTA":
        return (
            f"#{campos[1]} | {campos[2]} | {campos[3]} "
            f"| maior lance: {campos[4]} | líder: {campos[5]}"
        )
    if tipo == "FIM_LISTA":
        return "Fim da lista."
    if tipo == "ERRO":
        return f"Erro: {'|'.join(campos[1:])}"
    if tipo == "TCHAU":
        return "Desconectado."
    return linha


def receber_mensagens(entrada, mensagens_recebidas, acompanhando_leiloes, trava_acompanhamento):
    try:
        for linha in entrada:
            linha = linha.rstrip()
            with trava_acompanhamento:
                if acompanhando_leiloes.is_set():
                    print(f"\n[SERVIDOR] {formatar_mensagem(linha)}", flush=True)
                else:
                    mensagens_recebidas.put(linha)
    except OSError as erro:
        with trava_acompanhamento:
            if acompanhando_leiloes.is_set():
                print(f"\n[SISTEMA] Erro ao receber dados: {erro}", flush=True)
            else:
                mensagens_recebidas.put(f"ERRO|Falha ao receber dados: {erro}")
    finally:
        with trava_acompanhamento:
            if acompanhando_leiloes.is_set():
                print("\n[SISTEMA] Conexão encerrada pelo servidor.", flush=True)
            else:
                mensagens_recebidas.put(FIM_DA_CONEXAO)


def solicitar_texto(pergunta):
    try:
        return input(pergunta)
    except EOFError:
        return None


def solicitar_valor(pergunta, minimo):
    while True:
        entrada = solicitar_texto(pergunta)
        if entrada is None:
            return None
        try:
            valor = float(entrada.strip().replace(",", "."))
            if math.isfinite(valor) and valor >= minimo:
                return valor
        except ValueError:
            pass
        print(f"Informe um valor numérico igual ou maior que {minimo}.")


def solicitar_inteiro(pergunta, minimo, maximo):
    while True:
        entrada = solicitar_texto(pergunta)
        if entrada is None:
            return None
        try:
            valor = int(entrada.strip())
            if minimo <= valor <= maximo:
                return valor
        except ValueError:
            pass
        print(f"Informe um número inteiro entre {minimo} e {maximo}.")


def cadastrar_produto(saida):
    nome_produto = solicitar_texto("Nome do produto: ")
    if nome_produto is None:
        return
    if not nome_produto.strip() or "|" in nome_produto:
        print("Nome inválido. Informe um nome sem o caractere |.")
        return

    lance_inicial = solicitar_valor("Lance inicial em R$ (ex.: 10,50): ", 0)
    if lance_inicial is None:
        return
    duracao_segundos = solicitar_inteiro(
        "Duração do leilão em segundos (de 1 a 86400): ", 1, 86400
    )
    if duracao_segundos is None:
        return
    saida.sendall(
        f"PRODUTO|{nome_produto.strip()}|{lance_inicial}|{duracao_segundos}\n".encode("utf-8")
    )
    print("Cadastro enviado. O servidor confirmará o início do leilão.")


def enviar_lance(saida):
    id_leilao = solicitar_inteiro("Número (ID) do leilão: ", 1, sys.maxsize)
    if id_leilao is None:
        return
    valor = solicitar_valor("Valor do seu lance em R$ (ex.: 15,75): ", 0)
    if valor is None:
        return
    saida.sendall(f"LANCE|{id_leilao}|{valor}\n".encode("utf-8"))
    print("Lance enviado. Aguarde a confirmação do servidor.")


def mostrar_ajuda():
    print("\nComo participar:")
    print("- Cadastre o produto informando nome, lance inicial e duração.")
    print("- Acompanhe os leilões ao vivo para ver os lances e os vencedores.")
    print("- Digite 'lance' durante o acompanhamento para fazer uma oferta sem sair da tela.")
    print("- O primeiro lance deve alcançar o valor inicial; os próximos devem superar o maior lance.")
    print("- O servidor anuncia os lances e informa o vencedor quando o tempo terminar.")


def imprimir_mensagens_pendentes(mensagens_recebidas):
    while True:
        try:
            linha = mensagens_recebidas.get_nowait()
        except queue.Empty:
            return
        if linha == FIM_DA_CONEXAO:
            print("[SISTEMA] Conexão encerrada pelo servidor.")
        else:
            print(f"\n[SERVIDOR] {formatar_mensagem(linha)}")


def acompanhar_leiloes(saida, mensagens_recebidas, modo_acompanhamento, trava_acompanhamento):
    with trava_acompanhamento:
        imprimir_mensagens_pendentes(mensagens_recebidas)
        modo_acompanhamento.set()
        print("\n=== Acompanhamento ao vivo dos leilões ===")
        print("Lances e encerramentos aparecerão aqui em tempo real.")
    saida.sendall(b"LISTAR\n")
    try:
        while True:
            comando = solicitar_texto(
                "Digite 'lance' para ofertar ou 'voltar' para retornar ao menu: "
            )
            if comando is None:
                saida.sendall(b"SAIR\n")
                return
            if comando.strip().lower() == "voltar":
                return
            if comando.strip().lower() == "lance":
                enviar_lance(saida)
            else:
                print("Digite 'lance' para fazer uma oferta ou 'voltar' para retornar ao menu.")
    finally:
        with trava_acompanhamento:
            modo_acompanhamento.clear()


def executar_menu(saida, mensagens_recebidas, modo_acompanhamento, trava_acompanhamento):
    while True:
        print("\n=== Menu do leilão ===")
        print("1 - Cadastrar produto e iniciar leilão")
        print("2 - Acompanhar leilões ao vivo")
        print("3 - Ajuda")
        print("0 - Sair")
        opcao = solicitar_texto("Escolha uma opção: ")
        if opcao is None:
            saida.sendall(b"SAIR\n")
            return

        imprimir_mensagens_pendentes(mensagens_recebidas)
        opcao = opcao.strip()
        if opcao == "1":
            cadastrar_produto(saida)
        elif opcao == "2":
            acompanhar_leiloes(saida, mensagens_recebidas, modo_acompanhamento, trava_acompanhamento)
        elif opcao == "3":
            mostrar_ajuda()
        elif opcao == "0":
            saida.sendall(b"SAIR\n")
            return
        else:
            print("Opção inválida. Escolha 0, 1, 2 ou 3.")


def main():
    if len(sys.argv) > 4:
        print("Uso: python3 cliente_leilao.py [servidor] [porta] [nome]", file=sys.stderr)
        return
    endereco_servidor = sys.argv[1] if len(sys.argv) >= 2 else HOST_PADRAO
    try:
        porta = int(sys.argv[2]) if len(sys.argv) >= 3 else PORTA_PADRAO
        if not 1 <= porta <= 65535:
            raise ValueError
    except ValueError:
        print("Porta inválida.", file=sys.stderr)
        return

    nome = sys.argv[3].strip() if len(sys.argv) >= 4 else solicitar_texto("Nome do participante: ")
    if nome is None or not nome.strip() or "|" in nome:
        print("Nome inválido. O nome não pode estar vazio nem conter |.", file=sys.stderr)
        return
    nome = nome.strip()

    try:
        with socket.create_connection((endereco_servidor, porta)) as soquete:
            entrada = soquete.makefile("r", encoding="utf-8")
            soquete.sendall(f"OLA|{nome}\n".encode("utf-8"))
            resposta_inicial = entrada.readline().rstrip()
            if not resposta_inicial:
                print("O servidor encerrou a conexão durante o cadastro.", file=sys.stderr)
                return
            if resposta_inicial.startswith("ERRO|"):
                print(f"Cadastro recusado: {resposta_inicial[5:]}", file=sys.stderr)
                return
            print(f"[SERVIDOR] {formatar_mensagem(resposta_inicial)}")

            mensagens_recebidas = queue.Queue()
            modo_acompanhamento = threading.Event()
            trava_acompanhamento = threading.Lock()
            thread_leitor = threading.Thread(
                target=receber_mensagens,
                args=(entrada, mensagens_recebidas, modo_acompanhamento, trava_acompanhamento),
                name="leitor-servidor",
                daemon=True,
            )
            thread_leitor.start()
            try:
                executar_menu(
                    soquete, mensagens_recebidas, modo_acompanhamento, trava_acompanhamento
                )
            except KeyboardInterrupt:
                print("\nEncerrando cliente...")
                soquete.sendall(b"SAIR\n")
    except OSError as erro:
        print(f"Não foi possível conectar ao servidor: {erro}", file=sys.stderr)


if __name__ == "__main__":
    main()
