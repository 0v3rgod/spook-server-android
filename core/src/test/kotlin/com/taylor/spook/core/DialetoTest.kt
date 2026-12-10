package com.taylor.spook.core

import com.taylor.spook.core.model.Mensagem
import com.taylor.spook.core.model.Task
import com.taylor.spook.core.server.Hub
import com.taylor.spook.core.store.SqliteStore
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrato JSON entre o app Android (PentestLink) e os dois servidores:
 * o hub_store.py (relay/Arch) e este Hub Kotlin.
 *
 * As fixtures em resources/dialeto sao a saida REAL de hub_store.py,
 * geradas por tests/gerar_fixtures_dialeto.py no repo pentestlink-servidor.
 * O parser abaixo e a copia exata do que o app faz:
 *   - HubStore.deMap (chat)
 *   - NotificacaoPcServico.taskDeJson (tasks)
 *   - RelatoriosClient.listar (relatorios)
 *
 * Se o Python ou o Kotlin mudarem um nome/unidade, este teste quebra antes do
 * celular ficar sem mensagem, task ou relatorio.
 */
class DialetoTest {

    private fun fixture(nome: String): JSONObject {
        val bruto = javaClass.getResource("/dialeto/$nome")
            ?: throw AssertionError("fixture ausente: $nome")
        return JSONObject(bruto.readText())
    }

    // ---------------- parsers do app (copiados de proposito) ----------------

    private fun mensagemDoApp(j: JSONObject): HubStoreMensagem = HubStoreMensagem(
        id = j.optString("id"),
        ts = j.optLong("ts"),
        origem = j.optString("from").ifBlank { j.optString("autor") },
        tipo = j.optString("tipo").ifBlank { "texto" },
        texto = j.optString("texto"),
        arquivo = j.optString("arquivo"),
    )

    private fun taskDoApp(j: JSONObject): HubStoreTask = HubStoreTask(
        id = j.optString("id"),
        titulo = j.optString("titulo"),
        feito = j.optBoolean("feito"),
        criadoPor = j.optString("criado_por", j.optString("criadoPor")),
        ts = j.optLong("ts"),
        dueDate = j.optLong("due_date", j.optLong("dueDate")),
    )

    private data class HubStoreMensagem(
        val id: String,
        val ts: Long,
        val origem: String,
        val tipo: String,
        val texto: String,
        val arquivo: String,
    )

    private data class HubStoreTask(
        val id: String,
        val titulo: String,
        val feito: Boolean,
        val criadoPor: String,
        val ts: Long,
        val dueDate: Long,
    )

    // --------------------------- Python -> app ------------------------------

    @Test
    fun `mensagem do python e lida pelo parser do app`() {
        val m = mensagemDoApp(fixture("mensagem_python.json"))
        assertEquals("msg-fixture", m.id)
        assertEquals("oi do python", m.texto)
        assertEquals("arch", m.origem)
        assertEquals("texto", m.tipo)
        // ms, nunca segundos: 1.79e9 seria 1970 no calendario do app
        assertTrue("ts do python tem que ser ms: ${m.ts}", m.ts > 1_600_000_000_000L)
        // o anexo tem que estar no topo, senao o TelaHub nao mostra o card
        assertEquals("media/foto.jpg", m.arquivo)
    }

    @Test
    fun `task do python e lida pelo parser do app`() {
        val t = taskDoApp(fixture("task_python.json"))
        assertEquals("task-fixture", t.id)
        assertEquals("comprar cabo", t.titulo)
        assertFalse(t.feito)
        assertEquals("arch", t.criadoPor)
        assertTrue("ts do python tem que ser ms: ${t.ts}", t.ts > 1_600_000_000_000L)
        // due_date tambem e ms; o lembrete usa esse valor direto
        assertEquals(1_796_865_063_000L, t.dueDate)
    }

    @Test
    fun `relatorio do python tem nome bytes iso e documentos`() {
        val r = fixture("relatorio_python.json")
        val nome = r.optString("nome", "").ifBlank { r.optString("base", "") }
        assertEquals("scan-fixture", nome)
        assertTrue("bytes tem que ser positivo", r.optLong("bytes") > 0)
        assertTrue("iso tem que ser UTC parseavel", r.optString("iso").endsWith("Z"))
        java.time.Instant.parse(r.optString("iso"))
        val docs = r.optJSONArray("documentos")!!
        val lista = (0 until docs.length()).map { docs.optString(it) }.toSet()
        assertEquals(setOf("pdf", "docx"), lista)
    }

    // --------------------------- Kotlin -> app ------------------------------

    @Test
    fun `task json do hub tambem e lida pelo parser do app`() {
        val store = SqliteStore(SqliteStore.IN_MEMORY)
        try {
            val hub = Hub(store = store, tokenValido = { true })
            val t = Task(
                id = "t-kotlin",
                texto = "pela ponte",
                criado = 1_796_865_063.0,
                extra = buildJsonObject {
                    put("criado_por", "android")
                    put("due_date", 1_796_865_063_000L)
                },
            )
            val lida = taskDoApp(JSONObject(hub.taskJson(t).toString()))
            assertEquals("t-kotlin", lida.id)
            assertEquals("pela ponte", lida.titulo)
            assertEquals("android", lida.criadoPor)
            assertEquals(1_796_865_063_000L, lida.ts)
            assertEquals(1_796_865_063_000L, lida.dueDate)
        } finally {
            store.close()
        }
    }

    @Test
    fun `mensagem json do hub tambem e lida pelo parser do app`() {
        val store = SqliteStore(SqliteStore.IN_MEMORY)
        try {
            val hub = Hub(store = store, tokenValido = { true })
            val m = Mensagem(
                id = "m-kotlin",
                texto = "com anexo",
                autor = "arch",
                tipo = "imagem",
                ts = 1_796_865_063.4,
                extra = buildJsonObject { put("arquivo", "media/foto.jpg") },
            )
            val lida = mensagemDoApp(JSONObject(hub.mensagemJson(m).toString()))
            assertEquals("m-kotlin", lida.id)
            assertEquals("com anexo", lida.texto)
            assertEquals("arch", lida.origem)
            assertEquals("imagem", lida.tipo)
            assertEquals(1_796_865_063_000L, lida.ts)
            assertEquals("media/foto.jpg", lida.arquivo)
        } finally {
            store.close()
        }
    }
}
