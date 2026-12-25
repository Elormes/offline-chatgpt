package com.pocket.assistant.core
object AppNameMatcher {
 private fun clean(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
 fun distance(a: String, b: String): Int {
  var prev = IntArray(b.length+1) { it }
  for(i in a.indices) { val row=IntArray(b.length+1);row[0]=i+1
   for(j in b.indices) row[j+1]=minOf(row[j]+1,prev[j+1]+1,prev[j]+if(a[i]==b[j]) 0 else 1)
   prev=row
  };return prev[b.length]
 }
 fun uniqueMatch(query: String, labels: List<String>): String? {
  val wanted=clean(query);if(wanted.length<4)return null
  val ranked=labels.map { it to distance(wanted,clean(it)) }.sortedBy { it.second }
  val best=ranked.firstOrNull()?:return null
  return best.first.takeIf { best.second <= (if(wanted.length<8) 1 else 2) && ranked.count { it.second==best.second }==1 }
 }
}
