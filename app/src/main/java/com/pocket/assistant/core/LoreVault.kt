package com.pocket.assistant.core
import android.content.Context
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteDatabase
import android.content.ContentValues
class LoreVault(context:Context):SQLiteOpenHelper(context,"jarvis-lore.db",null,1){
 override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE facts (id INTEGER PRIMARY KEY, text TEXT NOT NULL UNIQUE)")}
 override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){}
 fun remember(text:String){require(text.isNotBlank());writableDatabase.insertWithOnConflict("facts",null,ContentValues().apply{put("text",text.trim().take(2000))},SQLiteDatabase.CONFLICT_IGNORE)}
 fun facts():List<Pair<Long,String>> = readableDatabase.rawQuery("SELECT id,text FROM facts ORDER BY id DESC LIMIT 100",null).use{c->buildList{while(c.moveToNext())add(c.getLong(0) to c.getString(1))}}
 fun forget(id:Long){writableDatabase.delete("facts","id=?",arrayOf(id.toString()))}
 fun context(query:String):String{val words=query.lowercase().split(Regex("\\W+")).filter{it.length>2};return facts().filter{(_,t)->words.any{t.lowercase().contains(it)}}.take(5).joinToString("\n"){it.second}.take(1200)}
}
