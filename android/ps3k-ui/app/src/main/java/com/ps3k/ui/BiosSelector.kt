package com.ps3k.ui

import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.tooling.preview.Preview
import com.ps3k.i18n.str

@Composable
fun MyScreen() {
    Text(str("setup.bios.selectTitle"))
}

@Preview(showBackground = true)
@Composable
fun MyScreenPreview() {
    MyScreen()
}
