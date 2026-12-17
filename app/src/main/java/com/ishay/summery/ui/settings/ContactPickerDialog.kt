package com.ishay.summery.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ishay.summery.R
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Contact(val id: Long, val name: String, val numbers: List<String>)

/**
 * Lets the user pick contacts; returns each selected contact's name followed by its numbers,
 * so that any of them can be matched against a call-recording file name.
 */
@Composable
fun ContactPickerDialog(onDismiss: () -> Unit, onPicked: (List<String>) -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result ->
        granted = result
        denied = !result
    }

    var contacts by remember { mutableStateOf<List<Contact>?>(null) }
    LaunchedEffect(granted) {
        if (granted && contacts == null) contacts = withContext(Dispatchers.IO) { loadContacts(context) }
    }

    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    val all = contacts.orEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.imp_contacts_title)) },
        text = {
            Column {
                if (!granted) {
                    Text(stringResource(R.string.imp_contacts_permission_explain))
                    if (denied) Text(stringResource(R.string.imp_contacts_denied))
                    Button(
                        onClick = { requestPermission.launch(Manifest.permission.READ_CONTACTS) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.imp_contacts_allow)) }
                } else if (contacts == null) {
                    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.imp_contacts_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val visible = all.filter { c ->
                        query.isBlank() || c.name.contains(query, ignoreCase = true) || c.numbers.any { it.contains(query) }
                    }
                    if (all.isEmpty()) {
                        Text(stringResource(R.string.imp_contacts_empty))
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().height(360.dp)) {
                            items(visible, key = { it.id }) { contact ->
                                val checked = contact.id in selected
                                ListItem(
                                    headlineContent = { Text(contact.name) },
                                    supportingContent = { Text(contact.numbers.joinToString(", ")) },
                                    trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                                    modifier = Modifier.toggleable(
                                        value = checked,
                                        role = Role.Checkbox,
                                        onValueChange = { on ->
                                            selected = if (on) selected + contact.id else selected - contact.id
                                        },
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = {
                    onPicked(all.filter { it.id in selected }.flatMap { listOf(it.name) + it.numbers })
                },
            ) { Text(stringResource(R.string.imp_contacts_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.imp_contacts_cancel)) }
        },
    )
}

/** Phone numbers grouped by contact, sorted by name in the current locale. Blocking; call off the main thread. */
private fun loadContacts(context: Context): List<Contact> {
    val byId = HashMap<Long, Pair<String, LinkedHashSet<String>>>()
    context.contentResolver.query(
        Phone.CONTENT_URI,
        arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER),
        null,
        null,
        null,
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(Phone.CONTACT_ID)
        val nameColumn = cursor.getColumnIndexOrThrow(Phone.DISPLAY_NAME)
        val numberColumn = cursor.getColumnIndexOrThrow(Phone.NUMBER)
        while (cursor.moveToNext()) {
            val number = cursor.getString(numberColumn)?.trim().orEmpty()
            if (number.isEmpty()) continue
            val name = cursor.getString(nameColumn)?.trim().orEmpty()
            byId.getOrPut(cursor.getLong(idColumn)) { name to LinkedHashSet() }.second.add(number)
        }
    }
    val collator = Collator.getInstance(Locale.getDefault())
    return byId
        .map { (id, entry) -> Contact(id, entry.first.ifEmpty { entry.second.first() }, entry.second.toList()) }
        .sortedWith(Comparator { a, b -> collator.compare(a.name, b.name) })
}
