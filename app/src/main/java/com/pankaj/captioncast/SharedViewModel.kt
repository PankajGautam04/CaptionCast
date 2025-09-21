package com.pankaj.captioncast

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel

class SharedViewModel : ViewModel() {
    private val _captionText = MutableLiveData<String>("Caption will appear here")
    val captionText: LiveData<String> = _captionText

    fun updateCaption(text: String) {
        _captionText.postValue(text)
    }
}