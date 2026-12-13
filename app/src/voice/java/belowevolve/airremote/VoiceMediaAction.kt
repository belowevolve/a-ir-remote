package belowevolve.airremote

import android.R.drawable
import android.view.KeyEvent

internal enum class VoiceMediaAction(
    val icon: Int,
    val label: String,
    val keyCode: Int,
    val seekSeconds: Int? = null,
) {
    REWIND(drawable.ic_media_rew, "Перемотка назад", KeyEvent.KEYCODE_MEDIA_REWIND, -10),
    PLAY_PAUSE(drawable.ic_media_play, "Воспроизведение / пауза", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
    FAST_FORWARD(drawable.ic_media_ff, "Перемотка вперёд", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, 10);

    val intentAction = "belowevolve.airremote.media.$name"
}
