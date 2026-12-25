package local.z30.assistant.ui

import androidx.compose.ui.tooling.preview.Preview

// Shared by all eight required states. Rendering these is an IDE/device check.
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
@Preview(group = "320 × 640",name = "100%",widthDp = 320,heightDp = 640,fontScale = 1.0f)
@Preview(group = "320 × 640",name = "150%",widthDp = 320,heightDp = 640,fontScale = 1.5f)
@Preview(group = "320 × 640",name = "200%",widthDp = 320,heightDp = 640,fontScale = 2.0f)
@Preview(group = "390 × 844",name = "100%",widthDp = 390,heightDp = 844,fontScale = 1.0f)
@Preview(group = "390 × 844",name = "150%",widthDp = 390,heightDp = 844,fontScale = 1.5f)
@Preview(group = "390 × 844",name = "200%",widthDp = 390,heightDp = 844,fontScale = 2.0f)
@Preview(group = "844 × 390",name = "100%",widthDp = 844,heightDp = 390,fontScale = 1.0f)
@Preview(group = "844 × 390",name = "150%",widthDp = 844,heightDp = 390,fontScale = 1.5f)
@Preview(group = "844 × 390",name = "200%",widthDp = 844,heightDp = 390,fontScale = 2.0f)
@Preview(group = "840 × 1000",name = "100%",widthDp = 840,heightDp = 1000,fontScale = 1.0f)
@Preview(group = "840 × 1000",name = "150%",widthDp = 840,heightDp = 1000,fontScale = 1.5f)
@Preview(group = "840 × 1000",name = "200%",widthDp = 840,heightDp = 1000,fontScale = 2.0f)
internal annotation class LayoutMatrix
