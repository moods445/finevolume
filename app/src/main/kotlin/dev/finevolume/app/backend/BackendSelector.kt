package dev.finevolume.app.backend

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import dev.finevolume.app.shizuku.FineVolumeUserService
import dev.finevolume.app.shizuku.IFineVolumeService
import dev.finevolume.app.shizuku.ShizukuManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

@Singleton
class BackendSelector @Inject constructor(
    private val nativeBackend: NativeVolumeBackend,
    private val shizukuPlayerBackend: ShizukuPlayerBackend,
    shizukuManager: ShizukuManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _activeBackend = MutableStateFlow<VolumeBackend>(nativeBackend)
    val activeBackend: StateFlow<VolumeBackend> = _activeBackend
    private val component = ComponentName("dev.finevolume.app", FineVolumeUserService::class.java.name)
    private val userServiceArgs = Shizuku.UserServiceArgs(component)
        .daemon(false).processNameSuffix("service").debuggable(false).version(1)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shizukuPlayerBackend.bindUserService(IFineVolumeService.Stub.asInterface(service))
            _activeBackend.value = shizukuPlayerBackend
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            shizukuPlayerBackend.unbindUserService()
            _activeBackend.value = nativeBackend
        }
    }

    init {
        scope.launch {
            combine(shizukuManager.isConnected, shizukuManager.permissionGranted) { c, g -> c && g }
                .collect { canBind ->
                    if (canBind) {
                        try { Shizuku.bindUserService(userServiceArgs, serviceConnection) }
                        catch (e: Exception) { e.printStackTrace(); _activeBackend.value = nativeBackend }
                    } else {
                        try { Shizuku.unbindUserService(Shizuku.UserServiceArgs(component), serviceConnection, true) } catch (_: Exception) {}
                        _activeBackend.value = nativeBackend
                    }
                }
        }
    }
}
