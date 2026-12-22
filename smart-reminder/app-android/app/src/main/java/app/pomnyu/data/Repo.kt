package app.pomnyu.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Единственный источник данных. Все изменения — через update(); запись на диск — в фоне, атомарно.
 */
object Repo {
    private lateinit var file: File
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "repo-io").apply { isDaemon = true } }
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> get() = _state
    @Volatile private var ready = false

    fun init(ctx: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            file = File(ctx.filesDir, "pomnyu.json")
            _state.value = runCatching { stateFrom(JSONObject(file.readText())) }.getOrElse { AppState() }
            ready = true
        }
    }

    val s: AppState get() = _state.value

    @Synchronized
    fun update(f: (AppState) -> AppState) {
        val next = f(_state.value)
        if (next === _state.value) return
        _state.value = next
        val json = next.toJson().toString()
        io.execute {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json)
            tmp.renameTo(file)
        }
    }

    fun newId(): Long {
        var id = 0L
        update { id = it.nextId; it.copy(nextId = it.nextId + 1) }
        return id
    }

    fun upsertTask(t: Task) = update { st ->
        val i = st.tasks.indexOfFirst { it.id == t.id }
        st.copy(tasks = if (i < 0) listOf(t) + st.tasks else st.tasks.toMutableList().also { it[i] = t })
    }

    fun task(id: Long): Task? = s.tasks.firstOrNull { it.id == id }

    fun editTask(id: Long, f: (Task) -> Task) = update { st ->
        st.copy(tasks = st.tasks.map { if (it.id == id) f(it) else it })
    }

    fun deleteTask(id: Long) = update { st -> st.copy(tasks = st.tasks.filterNot { it.id == id }) }

    fun upsertPlace(p: Place) = update { st ->
        val i = st.places.indexOfFirst { it.id == p.id }
        st.copy(places = if (i < 0) st.places + p else st.places.toMutableList().also { it[i] = p })
    }

    fun deletePlace(id: String) = update { st -> st.copy(places = st.places.filterNot { it.id == id }) }

    fun log(kind: String, text: String, t: Long = System.currentTimeMillis()) = update { st ->
        st.copy(log = (listOf(LogEntry(t, kind, text)) + st.log).take(400))
    }

    fun settings(f: (Settings) -> Settings) = update { it.copy(settings = f(it.settings)) }

    /** Место по ссылке задачи: id или «kind:HOME». */
    fun resolvePlace(ref: String?, st: AppState = s): Place? {
        if (ref == null) return null
        if (ref.startsWith("kind:")) {
            val k = ref.removePrefix("kind:")
            return st.places.firstOrNull { it.kind.name == k }
        }
        return st.places.firstOrNull { it.id == ref }
    }
}
