package com.pocket.assistant.core
object MessagePolicy {
 fun recipientMatches(expected:String,visible:String):Boolean=expected.trim().removePrefix("@").lowercase().let{it.isNotEmpty()&&it==visible.trim().removePrefix("@").lowercase()}
 fun canSend(approved:Boolean,expectedPackage:String,visiblePackage:String,verified:Boolean):Boolean=approved&&expectedPackage.isNotBlank()&&expectedPackage==visiblePackage&&verified
}
