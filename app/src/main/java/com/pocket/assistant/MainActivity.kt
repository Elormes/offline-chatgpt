package com.pocket.assistant

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.pocket.assistant.core.MusicPlayer
import com.pocket.assistant.ui.AssistantApp

class MainActivity : ComponentActivity() {

    private val vm: AssistantViewModel by viewModels()

    private var recognizer: SpeechRecognizer? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val assistantRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { }

    override fun onResume() {
        super.onResume()
        vm.refreshHiddenState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askForPermissions()
        setContent {
            AssistantApp(
                vm = vm,
                onStartSpeech = { callback -> startSpeech(callback) },
                onRequestDefaultAssistant = ::requestDefaultAssistant
            )
        }
    }

    private fun askForPermissions() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_CONTACTS)
            add(MusicPlayer.permissions().first())
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val needed = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }

    private fun startSpeech(onResult: (String) -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            Toast.makeText(this,"No on-device speech recognizer. Install offline speech support or type instead; nothing is sent online.",Toast.LENGTH_LONG).show(); return
        }
        vm.cueListening()
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { vm.listening.value = true }
                override fun onBeginningOfSpeech() { }
                override fun onRmsChanged(value: Float) { }
                override fun onBufferReceived(buffer: ByteArray?) { }
                override fun onEndOfSpeech() { vm.listening.value = false }
                override fun onError(error: Int) { vm.listening.value = false; Toast.makeText(this@MainActivity,"Offline speech unavailable ($error). Try typing.",Toast.LENGTH_SHORT).show() }
                override fun onResults(results: Bundle?) { vm.listening.value = false; results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { onResult(it) } }
                override fun onPartialResults(results: Bundle?) { }
                override fun onEvent(type: Int, params: Bundle?) { }
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
            })
        }
    }
    private fun requestDefaultAssistant() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                if (roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                    Toast.makeText(this, "JARVIS is already your default assistant.", Toast.LENGTH_SHORT).show()
                } else {
                    assistantRoleLauncher.launch(roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                }
                return
            }
        }
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }.onFailure {
            Toast.makeText(this, "Open Android default app settings to choose JARVIS.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() { vm.listening.value = false; recognizer?.destroy(); super.onDestroy() }
}
